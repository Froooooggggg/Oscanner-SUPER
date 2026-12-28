"""Archive a fresh Windows staging directory. Refuse unexpected or private files."""
import os
import sys
from pathlib import Path
from tempfile import NamedTemporaryFile
from zipfile import ZipFile, ZIP_DEFLATED

REQUIRED = {"LICENSE", "NOTICE.md", "PRIVACY.md", "README.txt", "Setup.cmd", "Setup.ps1", "Oscanner.exe",
            "app/node.exe", "app/pc/server.mjs", "app/pc/pairing.mjs", "licenses/llama-PC-MIT.txt",
            "licenses/Node-LICENSE.txt", "licenses/THIRD_PARTY.md"}
ALLOWED = ("licenses/", "app/private/layout-env/Scripts/", "app/private/pc/runtime/",
           "app/private/rebuild/node_modules/playwright-core/", "app/core/ocr/src/main/assets/paddle/",
           "app/feature/text/src/main/assets/math/")
FILES = REQUIRED | {"app/private/rebuild/config.json", "app/private/rebuild/package.json"}
FILES |= {"app/pc/" + name for name in (
    "layout.mjs", "paddle.mjs", "page-plan.mjs", "rebuild.mjs", "recover.mjs", "desktop.ps1",
    "start.ps1", "stop.ps1", "paddle.ps1", "layout.py", "index.html")}
BLOCK = {"direct_url.json", "pairing", "token", "layout.onnx", "agents.md", "local.properties",
         ".git", ".codex", "secrets.properties", "signing.properties", "keystore.properties"}


def entries(root):
    for directory, dirs, files in os.walk(root, onerror=fail):
        base = Path(directory)
        for name in dirs + files:
            path = base / name
            if path.is_symlink() or path.is_junction():
                raise ValueError(path)
        dirs[:] = sorted(d for d in dirs if d not in ("__pycache__", "pip") and not d.startswith("pip-"))
        for name in sorted(files):
            path = base / name
            rel = path.relative_to(root)
            if name.lower() == "pass" or any(p.lower() in BLOCK or p.lower().startswith(".env") for p in rel.parts):
                raise ValueError(rel)
            if path.suffix.lower() in {".key", ".pem", ".pfx", ".p12", ".jks", ".keystore", ".gguf", ".log",
                                       ".tmp", ".pyc", ".db", ".sqlite", ".apk", ".zip", ".jpg", ".jpeg", ".pdf"}:
                raise ValueError(rel)
            if rel.as_posix() not in FILES and not rel.as_posix().startswith(ALLOWED):
                raise ValueError(rel)
            yield path, rel


def fail(error):
    raise error


def archive(root):
    target = Path(str(root) + ".zip")
    if target.exists():
        raise FileExistsError(target)
    with NamedTemporaryFile(dir=root.parent, delete=False) as f:
        tmp = Path(f.name)
    try:
        missing = REQUIRED.copy()
        with ZipFile(tmp, "w", ZIP_DEFLATED, compresslevel=4) as out:
            for path, rel in entries(root):
                out.write(path, Path("OscannerSUPER") / rel)
                if path.stat().st_size:
                    missing.discard(rel.as_posix())
        if missing:
            raise ValueError(sorted(missing))
        with ZipFile(tmp) as check:
            if check.testzip():
                raise ValueError("CRC mismatch")
        # Windows rename refuses to overwrite an existing archive.
        tmp.rename(target)
    finally:
        tmp.unlink(missing_ok=True)


if __name__ == "__main__":
    archive(Path(sys.argv[1]).resolve())
