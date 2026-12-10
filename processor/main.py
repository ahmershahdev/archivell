import csv
import hashlib
import io
import json
import warnings
import zipfile
from pathlib import PurePosixPath

from defusedxml import ElementTree
from fastapi import FastAPI, HTTPException, Query, Request
from PIL import Image
from pypdf import PdfReader
from starlette.concurrency import run_in_threadpool
from malware import MalwareDetected, ScannerUnavailable, scan

app = FastAPI(title="DMS File Processor")
MAX_BYTES = 10 * 1024 * 1024
MAX_TEXT = 100_000
TEXT_FORMATS = {"txt", "md", "csv", "json"}
IMAGE_FORMATS = {"png": "PNG", "jpg": "JPEG", "jpeg": "JPEG"}
Image.MAX_IMAGE_PIXELS = 25_000_000


def extract(data: bytes, kind: str) -> str:
    if kind in TEXT_FORMATS:
        text = data.decode("utf-8-sig")
        if "\x00" in text:
            raise ValueError("Unexpected binary content")
        if kind == "json":
            json.loads(text)
        if kind == "csv":
            for _ in csv.reader(io.StringIO(text), strict=True):
                pass
        return text
    if kind in IMAGE_FORMATS:
        with warnings.catch_warnings():
            warnings.simplefilter("error", Image.DecompressionBombWarning)
            with Image.open(io.BytesIO(data), formats=[IMAGE_FORMATS[kind]]) as picture:
                picture.verify()
            with Image.open(io.BytesIO(data), formats=[IMAGE_FORMATS[kind]]) as picture:
                picture.load()
        return ""
    if kind == "pdf":
        if not data.startswith(b"%PDF-"):
            raise ValueError("Invalid PDF signature")
        reader = PdfReader(io.BytesIO(data), strict=True)
        if reader.is_encrypted:
            raise ValueError("Encrypted PDF")
        return "\n".join((page.extract_text() or "")[:MAX_TEXT] for page in reader.pages[:50])
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        entries = archive.infolist()
        names = archive.namelist()
        if (len(entries) > 2000 or len(names) != len(set(names))
                or sum(entry.file_size for entry in entries) > 32 * 1024 * 1024
                or any("vbaproject" in name.lower() or name.lower().startswith("word/embeddings/")
                       for name in names)):
            raise ValueError("Unsupported document archive")
        types = ElementTree.fromstring(archive.read("[Content_Types].xml"))
        if not any(node.attrib.get("PartName") == "/word/document.xml"
                   and node.attrib.get("ContentType") ==
                   "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"
                   for node in types):
            raise ValueError("Invalid Word content type")
        if archive.getinfo("word/document.xml").file_size > MAX_BYTES or archive.testzip() is not None:
            raise ValueError("Corrupt document archive")
        root = ElementTree.fromstring(archive.read("word/document.xml"))
        ns = {"w": "http://schemas.openxmlformats.org/wordprocessingml/2006/main"}
        return "\n".join("".join(node.text or "" for node in paragraph.findall(".//w:t", ns))
                         for paragraph in root.findall(".//w:p", ns))


@app.get("/health")
def health():
    return {"status": "ok"}


@app.post("/inspect")
async def inspect(request: Request, filename: str = Query(min_length=1, max_length=255)):
    kind = PurePosixPath(filename).suffix.lower().removeprefix(".")
    if kind not in TEXT_FORMATS | IMAGE_FORMATS.keys() | {"docx", "pdf"}:
        raise HTTPException(415, "Unsupported file type")
    data = bytearray()
    async for chunk in request.stream():
        if len(data) + len(chunk) > MAX_BYTES:
            raise HTTPException(413, "File exceeds 10 MB")
        data.extend(chunk)
    if not data:
        raise HTTPException(422, "The file is empty")
    try:
        content = bytes(data)
        await run_in_threadpool(scan, content)
    except MalwareDetected as exc:
        raise HTTPException(403, "This upload was rejected by malware screening") from exc
    except ScannerUnavailable as exc:
        raise HTTPException(503, "Upload screening is temporarily unavailable") from exc
    try:
        text = (await run_in_threadpool(extract, content, kind)).replace("\x00", " ")[:MAX_TEXT]
    except Exception as exc:
        raise HTTPException(422, f"Could not read this {kind.upper()} file") from exc
    return {"sha256": hashlib.sha256(content).hexdigest(), "format": kind, "text": text}
