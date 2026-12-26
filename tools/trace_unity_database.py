"""Resolve exact AssetBundle addresses using a UnityDataTool v2.7 analyzer database."""

import argparse
from collections import deque
import json
from pathlib import Path
import sqlite3


def inspect(db_path, address):
    with sqlite3.connect(db_path.resolve(strict=True).as_uri() + "?mode=ro", uri=True) as db:
        roots = db.execute("SELECT object FROM assetbundle_assets WHERE name = ? COLLATE BINARY", (address,)).fetchall()
        if len(roots) != 1:
            return {"address": address, "status": "AMBIGUOUS" if roots else "UNVERIFIED", "complete": False}
        (root,), = roots
        pending = deque([root])
        nodes = {}
        edges = []

        def location(object_id):
            return db.execute(
                "SELECT archive, serialized_file, object_id, type, name FROM object_view WHERE id = ?",
                (object_id,),
            ).fetchone()

        while pending:
            current = pending.popleft()
            if current in nodes:
                continue
            if len(nodes) >= 10_000:
                raise ValueError("Unity object limit exceeded")
            archive, file, path_id, kind, name = location(current)
            nodes[current] = {"id": [archive, file, path_id], "type": kind, "name": name}
            outgoing = db.execute("""
                SELECT referenced_object, property_path FROM refs_view WHERE object = ?
                UNION ALL
                SELECT dependency, 'preload' FROM preload_dependencies WHERE object = ?
                ORDER BY 2, 1
                """, (current, current))
            for target, field in outgoing:
                if len(edges) >= 50_000:
                    raise ValueError("Unity edge limit exceeded")
                match = location(target)
                if match:
                    state = "RESOLVED"
                    destination = list(match[:3])
                    if target not in nodes:
                        pending.append(target)
                else:
                    dangling = db.execute("""
                        SELECT f.name, d.object_id FROM dangling_refs d
                        JOIN serialized_files f ON f.id = d.serialized_file WHERE d.id = ?
                        """, (target,)).fetchone()
                    state = "EXTERNAL_NOT_SUPPLIED" if dangling else "UNVERIFIED"
                    destination = [None, *dangling] if dangling else None
                edges.append({"from": nodes[current]["id"], "field": field, "status": state, "to": destination})
    # A database built with --skip-references cannot prove closure.
    complete = any(edge["field"] != "preload" for edge in edges) and all(edge["status"] == "RESOLVED" for edge in edges)
    return {"address": address, "status": "RESOLVED", "rootObject": nodes[root]["id"],
            "complete": complete, "nodes": list(nodes.values()), "edges": edges}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("database", type=Path)
    parser.add_argument("--address", required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if args.output.resolve() == args.database.resolve():
        parser.error("Choose a separate evidence destination")
    report = {"schemaVersion": 1, "graph": inspect(args.database, args.address)}
    args.output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8", newline="\n")
