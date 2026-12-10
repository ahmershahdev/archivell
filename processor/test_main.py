import hashlib
import io
import zipfile

from fastapi.testclient import TestClient

from main import MAX_BYTES, app

client = TestClient(app)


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
        ("empty.txt", b"", 422),
        ("large.txt", b"x" * (MAX_BYTES + 1), 413),
    ]:
        assert client.post("/inspect", params={"filename": name}, content=content).status_code == status
