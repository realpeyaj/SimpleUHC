#!/usr/bin/env python3
"""
Standalone, read-only SimpleUHC Web Stats Dashboard server.
Zero external dependencies for SQLite (uses Python 3 stdlib only, ~15 MB RAM,
reads simpleuhc.db in SQLite WAL read-only mode so it never locks Minecraft).
"""

from __future__ import annotations

import argparse
import json
import os
import sqlite3
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

STATIC_INDEX = Path(__file__).with_name("index.html")

LEADERBOARD_SQL_SQLITE = {
    "elo": "SELECT uuid, name, elo, wins, kills, deaths, games_played, win_streak FROM player_stats ORDER BY elo DESC, wins DESC LIMIT ?",
    "wins": "SELECT uuid, name, elo, wins, kills, deaths, games_played, win_streak FROM player_stats ORDER BY wins DESC, elo DESC LIMIT ?",
    "kills": "SELECT uuid, name, elo, wins, kills, deaths, games_played, win_streak FROM player_stats ORDER BY kills DESC, elo DESC LIMIT ?",
    "deaths": "SELECT uuid, name, elo, wins, kills, deaths, games_played, win_streak FROM player_stats ORDER BY deaths DESC, games_played DESC LIMIT ?",
    "kdr": "SELECT uuid, name, elo, wins, kills, deaths, games_played, win_streak FROM player_stats WHERE kills > 0 ORDER BY (CAST(kills AS REAL) / CASE WHEN deaths = 0 THEN 1 ELSE deaths END) DESC, kills DESC LIMIT ?",
    "streak": "SELECT uuid, name, elo, wins, kills, deaths, games_played, win_streak FROM player_stats ORDER BY win_streak DESC, wins DESC LIMIT ?",
}

LEADERBOARD_SQL_MYSQL = {
    "elo": "SELECT uuid, name, elo, wins, kills, deaths, games_played, win_streak FROM player_stats ORDER BY elo DESC, wins DESC LIMIT %s",
    "wins": "SELECT uuid, name, elo, wins, kills, deaths, games_played, win_streak FROM player_stats ORDER BY wins DESC, elo DESC LIMIT %s",
    "kills": "SELECT uuid, name, elo, wins, kills, deaths, games_played, win_streak FROM player_stats ORDER BY kills DESC, elo DESC LIMIT %s",
    "deaths": "SELECT uuid, name, elo, wins, kills, deaths, games_played, win_streak FROM player_stats ORDER BY deaths DESC, games_played DESC LIMIT %s",
    "kdr": "SELECT uuid, name, elo, wins, kills, deaths, games_played, win_streak FROM player_stats WHERE kills > 0 ORDER BY (kills / GREATEST(deaths, 1)) DESC, kills DESC LIMIT %s",
    "streak": "SELECT uuid, name, elo, wins, kills, deaths, games_played, win_streak FROM player_stats ORDER BY win_streak DESC, wins DESC LIMIT %s",
}


def format_player(row: tuple) -> dict:
    uuid, name, elo, wins, kills, deaths, games_played, win_streak = row
    kdr = float(kills) if deaths == 0 else round(kills / deaths, 2)
    winrate = 0.0 if games_played == 0 else round((wins * 100.0) / games_played, 1)
    return {
        "uuid": uuid,
        "name": name,
        "elo": int(elo),
        "wins": int(wins),
        "kills": int(kills),
        "deaths": int(deaths),
        "games_played": int(games_played),
        "win_streak": int(win_streak),
        "kdr": round(kdr, 2),
        "winrate": winrate,
    }


def format_match(row: tuple) -> dict:
    mid, played_at, mode, winner, winner_kills, participants, duration_seconds = row
    return {
        "id": int(mid),
        "played_at": int(played_at),
        "mode": mode,
        "winner": winner,
        "winner_kills": int(winner_kills),
        "participants": int(participants),
        "duration_seconds": int(duration_seconds),
    }


class StatsReader:
    def __init__(self, args: argparse.Namespace) -> None:
        self.db_type = args.db_type
        self.sqlite_path = Path(args.db).resolve() if args.db else None
        self.mysql_cfg = {
            "host": args.mysql_host,
            "port": args.mysql_port,
            "database": args.mysql_database,
            "user": args.mysql_user,
            "password": args.mysql_password,
        }

    def _connect_sqlite(self) -> sqlite3.Connection:
        if not self.sqlite_path or not self.sqlite_path.exists():
            raise FileNotFoundError(f"Database not found: {self.sqlite_path}")
        uri = f"file:{self.sqlite_path.as_posix()}?mode=ro"
        return sqlite3.connect(uri, uri=True, timeout=5.0)

    def _connect_mysql(self):
        import pymysql  # Optional dependency only when --db-type mysql is used

        return pymysql.connect(**self.mysql_cfg, connect_timeout=5, read_timeout=5)

    def leaderboard(self, category: str, limit: int) -> list[dict]:
        cat = category if category in LEADERBOARD_SQL_SQLITE else "elo"
        safe_limit = max(1, min(limit, 50))
        if self.db_type == "mysql":
            with self._connect_mysql() as conn, conn.cursor() as cur:
                cur.execute(LEADERBOARD_SQL_MYSQL[cat], (safe_limit,))
                return [format_player(r) for r in cur.fetchall()]
        with self._connect_sqlite() as conn:
            rows = conn.execute(LEADERBOARD_SQL_SQLITE[cat], (safe_limit,)).fetchall()
            return [format_player(r) for r in rows]

    def find_player(self, name: str) -> dict | None:
        clean = name.strip()
        if not clean or len(clean) > 32:
            return None
        if self.db_type == "mysql":
            with self._connect_mysql() as conn, conn.cursor() as cur:
                cur.execute(
                    "SELECT uuid, name, elo, wins, kills, deaths, games_played, win_streak "
                    "FROM player_stats WHERE LOWER(name) = LOWER(%s) LIMIT 1",
                    (clean,),
                )
                row = cur.fetchone()
                return format_player(row) if row else None
        with self._connect_sqlite() as conn:
            row = conn.execute(
                "SELECT uuid, name, elo, wins, kills, deaths, games_played, win_streak "
                "FROM player_stats WHERE LOWER(name) = LOWER(?) LIMIT 1",
                (clean,),
            ).fetchone()
            return format_player(row) if row else None

    def history(self, limit: int) -> list[dict]:
        safe_limit = max(1, min(limit, 50))
        if self.db_type == "mysql":
            with self._connect_mysql() as conn, conn.cursor() as cur:
                cur.execute(
                    "SELECT id, played_at, mode, winner, winner_kills, participants, duration_seconds "
                    "FROM match_history ORDER BY id DESC LIMIT %s",
                    (safe_limit,),
                )
                return [format_match(r) for r in cur.fetchall()]
        with self._connect_sqlite() as conn:
            try:
                rows = conn.execute(
                    "SELECT id, played_at, mode, winner, winner_kills, participants, duration_seconds "
                    "FROM match_history ORDER BY id DESC LIMIT ?",
                    (safe_limit,),
                ).fetchall()
                return [format_match(r) for r in rows]
            except sqlite3.OperationalError:
                return []


def make_handler(reader: StatsReader, index_bytes: bytes):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, fmt: str, *args) -> None:
            return

        def _send_json(self, payload: object, status: int = 200) -> None:
            body = json.dumps(payload).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(body)

        def do_GET(self) -> None:
            parsed = urlparse(self.path)
            params = parse_qs(parsed.query)
            try:
                if parsed.path in ("/", "/index.html"):
                    self.send_response(200)
                    self.send_header("Content-Type", "text/html; charset=utf-8")
                    self.send_header("Content-Length", str(len(index_bytes)))
                    self.end_headers()
                    self.wfile.write(index_bytes)
                    return

                if parsed.path == "/api/leaderboard":
                    category = params.get("category", ["elo"])[0].lower()
                    limit = int(params.get("limit", ["25"])[0])
                    self._send_json({"category": category, "entries": reader.leaderboard(category, limit)})
                    return

                if parsed.path == "/api/player":
                    name = params.get("name", [""])[0]
                    player = reader.find_player(name)
                    if player is None:
                        self._send_json({"error": "Player not found"}, status=404)
                        return
                    self._send_json(player)
                    return

                if parsed.path == "/api/history":
                    limit = int(params.get("limit", ["15"])[0])
                    self._send_json({"matches": reader.history(limit)})
                    return

                self._send_json({"error": "Not found"}, status=404)
            except (ValueError, FileNotFoundError) as err:
                self._send_json({"error": str(err)}, status=400)
            except Exception:
                self._send_json({"error": "Database unavailable"}, status=503)

    return Handler


def main() -> None:
    parser = argparse.ArgumentParser(description="SimpleUHC Read-Only Web Stats Dashboard")
    parser.add_argument("--host", default=os.getenv("UHC_WEB_HOST", "0.0.0.0"))
    parser.add_argument("--port", type=int, default=int(os.getenv("UHC_WEB_PORT", "8080")))
    parser.add_argument("--db-type", choices=("sqlite", "mysql"), default=os.getenv("UHC_DB_TYPE", "sqlite"))
    parser.add_argument("--db", default=os.getenv("UHC_SQLITE_PATH", "./simpleuhc.db"))
    parser.add_argument("--mysql-host", default=os.getenv("UHC_MYSQL_HOST", "127.0.0.1"))
    parser.add_argument("--mysql-port", type=int, default=int(os.getenv("UHC_MYSQL_PORT", "3306")))
    parser.add_argument("--mysql-database", default=os.getenv("UHC_MYSQL_DATABASE", "simpleuhc"))
    parser.add_argument("--mysql-user", default=os.getenv("UHC_MYSQL_USER", "root"))
    parser.add_argument("--mysql-password", default=os.getenv("UHC_MYSQL_PASSWORD", ""))
    args = parser.parse_args()

    index_bytes = STATIC_INDEX.read_bytes()
    reader = StatsReader(args)
    server = ThreadingHTTPServer((args.host, args.port), make_handler(reader, index_bytes))
    print(f"SimpleUHC Dashboard listening on http://{args.host}:{args.port} ({args.db_type})")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
