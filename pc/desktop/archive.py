"""Archive only a freshly staged public build."""
import sys
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED

root = Path(sys.argv[1]).resolve()
with ZipFile(str(root)+".zip", "x", ZIP_DEFLATED, compresslevel=4) as out:
    for path in sorted(root.rglob("*")):
        parts = path.relative_to(root).parts
        if not path.is_file() or any(x in ("__pycache__", "pip") or x.startswith("pip-") for x in parts):
            continue
        if path.suffix in (".key", ".p12", ".gguf", ".log", ".pyc") or path.name in ("direct_url.json","pairing","token","layout.onnx"):
            raise ValueError(path)
        out.write(path, Path("OscannerSUPER").joinpath(*parts))
with ZipFile(str(root)+".zip") as check:
    if check.testzip():
        raise ValueError("CRC mismatch")
