import hashlib
import io
import zipfile
from pathlib import PurePosixPath

from defusedxml import ElementTree
from fastapi import FastAPI, HTTPException, Query, Request
from pypdf import PdfReader
from starlette.concurrency import run_in_threadpool

app = FastAPI(title="DMS File Processor")
MAX_BYTES = 10 * 1024 * 1024
MAX_TEXT = 100_000
TEXT_FORMATS = {"txt", "md", "csv", "json"}
IMAGE_SIGNATURES = {"png": b"\x89PNG\r\n\x1a\n", "jpg": b"\xff\xd8\xff", "jpeg": b"\xff\xd8\xff"}


def extract(data: bytes, kind: str) -> str:
    if kind in TEXT_FORMATS:
        return data.decode("utf-8-sig")
    if kind in IMAGE_SIGNATURES:
        if not data.startswith(IMAGE_SIGNATURES[kind]):
            raise ValueError("Invalid image signature")
        return ""
    if kind == "pdf":
        if not data.startswith(b"%PDF-"):
            raise ValueError("Invalid PDF signature")
        reader = PdfReader(io.BytesIO(data))
        if reader.is_encrypted:
            raise ValueError("Encrypted PDF")
        return "\n".join((page.extract_text() or "")[:MAX_TEXT] for page in reader.pages[:50])
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        document = archive.getinfo("word/document.xml")
        if document.file_size > MAX_BYTES:
            raise ValueError("Document XML exceeds limit")
        root = ElementTree.fromstring(archive.read(document))
        ns = {"w": "http://schemas.openxmlformats.org/wordprocessingml/2006/main"}
        return "\n".join("".join(node.text or "" for node in paragraph.findall(".//w:t", ns))
                         for paragraph in root.findall(".//w:p", ns))


@app.get("/health")
def health():
    return {"status": "ok"}


@app.post("/inspect")
async def inspect(request: Request, filename: str = Query(min_length=1, max_length=255)):
    kind = PurePosixPath(filename).suffix.lower().removeprefix(".")
    if kind not in TEXT_FORMATS | IMAGE_SIGNATURES.keys() | {"docx", "pdf"}:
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
        text = (await run_in_threadpool(extract, content, kind)).replace("\x00", " ")[:MAX_TEXT]
    except Exception as exc:
        raise HTTPException(422, f"Could not read this {kind.upper()} file") from exc
    return {"sha256": hashlib.sha256(content).hexdigest(), "format": kind, "text": text}
