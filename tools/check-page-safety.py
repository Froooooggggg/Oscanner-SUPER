"""Run Room migration and conditional updates against in-memory SQLite."""
import json
from pathlib import Path
import re
import sqlite3

data = Path(__file__).resolve().parents[1] / "core/data"
src = data / "src/main/kotlin/dev/olaf/oscanner/core/data/db"
dao = (src / "Daos.kt").read_text(encoding="utf-8")
migration = (src / "OscannerDatabase.kt").read_text(encoding="utf-8").split("Migration(4, 5)", 1)[1]


def query(name):
    sql = dao.split("suspend fun " + name + "(", 1)[0].rsplit("@Query(", 1)[1].strip()
    return sql[:-1].strip('"')


def schema(version):
    path = next((data / "schemas").glob(f"*/{version}.json"))
    db = sqlite3.connect(":memory:")
    db.execute("PRAGMA foreign_keys = ON")
    for table in json.loads(path.read_bytes())["database"]["entities"]:
        db.execute(table["createSql"].replace("$" + "{TABLE_NAME}", table["tableName"]))
        for trigger in table.get("contentSyncTriggers", []):
            db.execute(trigger)
    return db


def check(drop_triggers):
    db, target = schema(4), schema(5)
    db.execute("INSERT INTO documents(id,title,createdAt,updatedAt,state) VALUES(1,'Example',1,1,'Idle')")
    for i, edits, word in [(1, '{"redact":[[[0,0],[1,0],[1,1]]]}', 'privateword'), (2, '{}', 'visibleword')]:
        db.execute("""INSERT INTO pages(id,documentId,position,originalPath,renderPath,thumbPath,width,
            height,sizeBytes,editsJson,ocrText) VALUES (?,1,?,?,'old','thumb',10,10,10,?,?)""",
                   (i, i, '/rebuild-test-0/original.jpg' if i == 1 else '/regular/original.jpg', edits, word))

    def hits(term):
        return db.execute("SELECT docid FROM pages_fts WHERE pages_fts MATCH ?", (term,)).fetchall()

    assert hits('privateword') == [(1,)]
    triggers = db.execute("SELECT name,sql FROM sqlite_master WHERE type='trigger'").fetchall()
    if drop_triggers:
        for name, _ in triggers:
            db.execute(f"DROP TRIGGER {name}")
    for statement in re.findall(r'db\.execSQL\(("""[\s\S]*?"""|"[^"]*")\)', migration):
        db.execute(statement.strip('"'))
    if drop_triggers:
        for _, sql in triggers:
            db.execute(sql)
    for table in ('documents', 'pages'):
        pragma = f"PRAGMA table_info({table})"
        assert db.execute(pragma).fetchall() == target.execute(pragma).fetchall()
    assert not hits('privateword') and hits('visibleword') == [(2,)]
    rows = db.execute("SELECT revision,rebuilt,renderPath,thumbPath,ocrText FROM pages ORDER BY id").fetchall()
    assert rows == [(1, 1, None, None, None), (0, 0, 'old', 'thumb', 'visibleword')]
    assert db.execute(query("incompleteDocuments")).fetchall() == [(1,)]
    args = dict(id=2, editsJson='{}', expected=0, forget=False, renderPath='new', thumbPath='small', sizeBytes=25)
    assert db.execute(query("setEdits"), args).rowcount == 1
    assert hits('visibleword') == [(2,)]
    assert db.execute(query("setEdits"), args).rowcount == 0
    assert db.execute(query("setRender"), args).rowcount == 0
    args.update(expected=1, forget=True)
    assert db.execute(query("setRender"), args).rowcount == 1
    assert db.execute(query("setEdits"), args).rowcount == 1
    assert db.execute(query("setRender"), args).rowcount == 0
    assert not hits('visibleword')
    assert db.execute("SELECT renderPath,thumbPath,ocrText FROM pages WHERE id=2").fetchone() == (None,)*3
    db.execute("UPDATE documents SET sourceJob='example' WHERE id=1")
    assert db.execute(query("completedJob"), {"job": "example"}).fetchone() == (1,)
    db.close()
    target.close()


if __name__ == "__main__":
    check(True)
    check(False)
    print("Room 4 to 5, FTS, revision checks and job lookup passed")
