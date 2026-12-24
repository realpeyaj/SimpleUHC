# UHCRoyale Web Dashboard

Minimalist, read-only web UI for UHCRoyale leaderboards, player lookup, and match history.

Runs as a standalone process (~15 MB RAM) completely outside the Minecraft JVM so web traffic adds zero CPU, MSPT, or heap overhead to the game server.

## Run with SQLite (Zero Dependencies)

Requires Python 3.10+ (standard library only). Opens `uhcroyale.db` in read-only WAL mode (`?mode=ro`) so it never locks Minecraft writes.

```bash
python3 server.py --db /path/to/plugins/UHCRoyale/uhcroyale.db --host 0.0.0.0 --port 8080
```

## Run with MySQL / MariaDB

```bash
pip install pymysql
python3 server.py \
  --db-type mysql \
  --mysql-host 127.0.0.1 \
  --mysql-port 3306 \
  --mysql-database uhcroyale \
  --mysql-user root \
  --mysql-password secret \
  --host 0.0.0.0 \
  --port 8080
```

## JSON Endpoints

| Endpoint | Description |
| :--- | :--- |
| `GET /api/leaderboard?category=elo\|wins\|kills\|deaths\|kdr\|streak&limit=25` | Top ranked players |
| `GET /api/player?name=<username>` | Case-insensitive player stats lookup |
| `GET /api/history?limit=15` | Recent completed matches |
