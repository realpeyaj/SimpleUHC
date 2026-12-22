# SimpleUHC Web Stats Dashboard

Lightweight, read-only web dashboard for SimpleUHC leaderboards, player lookup, and match history.

Runs as a separate process (~15 MB RAM) so it adds **zero** CPU, MSPT, or heap overhead to your Minecraft server.

## Run with SQLite (Zero Dependencies — Python 3 stdlib only)

```bash
python3 server.py --db /path/to/plugins/SimpleUHC/simpleuhc.db --port 8080
```

Opens `simpleuhc.db` in read-only SQLite WAL mode (`?mode=ro`) so it never locks Minecraft writes.

## Run with MySQL / MariaDB

```bash
pip install pymysql
python3 server.py --db-type mysql --mysql-host 127.0.0.1 --mysql-database simpleuhc --mysql-user root --mysql-password secret --port 8080
```

## API Endpoints

- `GET /api/leaderboard?category=elo|wins|kills|deaths|kdr|streak&limit=25`
- `GET /api/player?name=<username>`
- `GET /api/history?limit=15`
