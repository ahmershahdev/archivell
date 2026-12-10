import hashlib
import io
import zipfile

import pytest
from fastapi.testclient import TestClient

import main
from main import MAX_BYTES, app
from malware import MalwareDetected, ScannerUnavailable

client = TestClient(app)


@pytest.fixture(autouse=True)
def clean_scanner(monkeypatch):
    monkeypatch.setattr(main, "scan", lambda data: None)


def test_text_content_and_hash():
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
        ("empty.txt", b"", 422),
        ("large.txt", b"x" * (MAX_BYTES + 1), 413),
    ]:
        assert client.post("/inspect", params={"filename": name}, content=content).status_code == status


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
