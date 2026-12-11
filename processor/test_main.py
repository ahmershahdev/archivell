import hashlib
import io
import zipfile
from unittest.mock import MagicMock

import pytest
from fastapi.testclient import TestClient
from PIL import Image
from pypdf import PdfWriter

import main
from main import MAX_BYTES, app
from malware import MalwareDetected, ScannerUnavailable

client = TestClient(app)


@pytest.fixture(autouse=True)
def clean_scanner(monkeypatch):
    monkeypatch.setattr(main, "scan", lambda data: None)


def test_text_content_and_hash():
    assert client.get('/health').json() == {'status': 'ok'}
    data = b"revision one"
    response = client.post("/inspect", params={"filename": "notes.txt"}, content=data)
    assert response.status_code == 200
    assert response.json() == {
        "sha256": hashlib.sha256(data).hexdigest(),
        "format": "txt",
        "text": "revision one",
    }


def test_docx_combines_text_runs():
    data = io.BytesIO()
    with zipfile.ZipFile(data, "w") as archive:
        archive.writestr("[Content_Types].xml", """
          <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
            <Override PartName="/word/document.xml"
                      ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
          </Types>
        """)
        archive.writestr("word/document.xml", """
          <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
            <w:body><w:p><w:r><w:t>work</w:t></w:r><w:r><w:t>flow</w:t></w:r></w:p></w:body>
          </w:document>
        """)
    response = client.post("/inspect", params={"filename": "notes.docx"}, content=data.getvalue())
    assert response.status_code == 200
    assert response.json()["text"] == "workflow"


def test_unsupported_invalid_and_oversized_uploads():
    for name, content, status in [
        ("program.exe", b"data", 415),
        ("invalid.pdf", b"data", 422),
        ("broken.png", b"\x89PNG\r\n\x1a\ninvalid", 422),
        ("broken.json", b'{"incomplete":', 422),
        ("binary.txt", b"text\0data", 422),
        ("empty.txt", b"", 422),
        ("large.txt", b"x" * (MAX_BYTES + 1), 413),
    ]:
        assert client.post("/inspect", params={"filename": name}, content=content).status_code == status


def test_supported_csv_image_and_pdf():
    image = io.BytesIO()
    Image.new('RGB', (2, 2)).save(image, format='PNG')
    pdf = io.BytesIO()
    writer = PdfWriter()
    writer.add_blank_page(width=72, height=72)
    writer.write(pdf)
    for name, data, text in [
        ('table.csv', b'first,second\n1,2', 'first,second\n1,2'),
        ('image.png', image.getvalue(), ''),
        ('scan.pdf', pdf.getvalue(), ''),
    ]:
        response = client.post('/inspect', params={'filename': name}, content=data)
        assert response.status_code == 200
        assert response.json()['text'] == text


def test_encrypted_pdf_is_rejected():
    pdf = io.BytesIO()
    writer = PdfWriter()
    writer.add_blank_page(width=72, height=72)
    writer.encrypt('fixture-only')
    writer.write(pdf)
    assert client.post('/inspect', params={'filename': 'encrypted.pdf'}, content=pdf.getvalue()).status_code == 422


@pytest.mark.parametrize('failure', ['embedded', 'wrong-type', 'oversize-entry', 'crc'])
def test_document_archive_failures(failure, monkeypatch):
    archive = MagicMock()
    entry = zipfile.ZipInfo('word/document.xml')
    archive.infolist.return_value = [entry]
    archive.namelist.return_value = ['word/document.xml', 'word/embeddings/attachment.bin'] if failure == 'embedded' else ['word/document.xml']
    content_type = 'application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml'
    part = '/wrong.xml' if failure == 'wrong-type' else '/word/document.xml'
    archive.read.return_value = f'<Types><Override PartName="{part}" ContentType="{content_type}"/></Types>'.encode()
    archive.getinfo.return_value.file_size = MAX_BYTES + 1 if failure == 'oversize-entry' else 5
    archive.testzip.return_value = 'word/document.xml' if failure == 'crc' else None
    opened = MagicMock()
    opened.__enter__.return_value = archive
    monkeypatch.setattr(main.zipfile, 'ZipFile', MagicMock(return_value=opened))
    assert client.post('/inspect', params={'filename': 'archive.docx'}, content=b'fixture').status_code == 422


@pytest.mark.parametrize(("result", "status"), [(MalwareDetected, 403), (ScannerUnavailable, 503)])
def test_screening_failure_prevents_processing(monkeypatch, result, status):
    def reject(data):
        raise result

    def unexpected(*args):
        pytest.fail("Unscreened file reached the parser")

    monkeypatch.setattr(main, "scan", reject)
    monkeypatch.setattr(main, "extract", unexpected)
    response = client.post("/inspect", params={"filename": "notes.txt"}, content=b"example")
    assert response.status_code == status
