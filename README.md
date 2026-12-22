# SimpleUHC

![Minecraft 26.3](https://img.shields.io/badge/Minecraft-26.3-991b1b?style=flat-square)
![Platform](https://img.shields.io/badge/Platform-Haybale%20%7C%20Canvas%20%7C%20Folia-27272a?style=flat-square)
![Java 25](https://img.shields.io/badge/Java-25-27272a?style=flat-square)
![License](https://img.shields.io/github/license/realpeyaj/SimpleUHC?style=flat-square&color=27272a)

A minimalist, region-threaded competitive UHC plugin built natively for **Haybale / Canvas 26.3**.

Engineered to run continuous back-to-back matches without server restarts, scaling cleanly from small private lobbies to 150+ player events.

---

## Overview

| Area | Details |
| :--- | :--- |
| **Match Modes** | Solo (`FFA`), Duo (`To2`), Trio (`To3`), Squad (`To4`), up to `To8` with live switching via `/uhc mode` or `/uhc host`. |
| **World Lifecycle** | Ephemeral match worlds with `0,0` biome validation, throttled async chunk pre-generation, standby pre-warming, and async unload/delete via Canvas `unloadWorldAsync`. |
| **Combat & Scenarios** | Instant stackable Golden Heads, Grace + Final Heal, smooth multi-stage World Border, Nether evacuation, animated Beacon Supply Crates (`ItemEdit`-compatible), and default `CutClean` + `HasteyBoys`. |
| **Deathmatch Arena** | Supports custom uneven-terrain arenas (`/uhc setdeathmatch`) with spaced team scatter, pre-fight freeze, build-height cap, exact `BlockData` restoration, and crash-safe recovery journaling. |
| **HUD & Spectators** | Diff-cached per-player Sidebar, overhead HP (`BELOW_NAME`), arena-isolated Tablist, directional ActionBar (center + border edge + nearest teammate), Spectator Teleport GUI (`F` / `/uhc tp`), and spectator chat isolation. |
| **Stats & Persistence** | Async SQLite (WAL) or MySQL/MariaDB via HikariCP with indexed Top-10 leaderboards, ELO, win rate, KDR, win streaks, match history, Discord webhooks, public Java API, and a standalone web dashboard. |

---

## Architecture & Performance

Built for `folia-supported: true` with zero blocking operations on server or region threads:

- **Region-Safe Scheduling:** Uses `GlobalRegionScheduler`, `RegionScheduler`, `EntityScheduler`, `AsyncScheduler`, `teleportAsync`, and `isOwnedByCurrentRegion` checks throughout.
- **Zero-Allocation Hot Paths:** `PlayerMoveEvent`, `BlockFromToEvent`, `BlockFormEvent`, and crate block guards short-circuit on volatile/empty checks outside active windows.
- **Large-Scale HUD Caching:** Shared `TabHeaderSnapshot`, version-gated `BELOW_NAME` health sync, pre-compiled nametag `Component` badges, and `O(1)` cached team counts eliminate `O(N²)` spikes at 100–200+ players.
- **Database Isolation:** All reads, writes, evictions, and leaderboard refreshes execute asynchronously off-thread with composite indexes across every leaderboard category.

---

## Requirements

- **Server:** Haybale 26.3 or Canvas 26.3
- **Java:** 25+
- **Optional Integrations:** PlaceholderAPI (`2.12.3+`), TAB, FancyNpcs, FancyHolograms, ItemEdit, LuckPerms, [Worlds](https://modrinth.com/plugin/worlds-1)

---

## Quick Start

1. Place `SimpleUHC-1.0.jar` in `plugins/` and start the server.
2. Stand at your lobby spawn and run `/uhc setlobby`.
3. *(Optional)* Stand at the center of your custom Deathmatch arena and run `/uhc setdeathmatch`.
4. *(Optional)* Spawn a lobby queue NPC with `/uhc npc create` and Top-10 leaderboards with `/uhc holo create elo`.
5. Configure live match presets anytime with `/uhc host`.

> **Upgrading:** Replace only the JAR. Existing `config.yml`, `messages.yml`, `crates.yml`, and `simpleuhc.db` files are preserved and new keys/tables are merged automatically.

---

## Commands

| Command | Permission | Description |
| :--- | :--- | :--- |
| `/uhc join` · `leave` · `toggle` | — | Join queue, leave/forfeit match, or toggle queue |
| `/uhc spectate` · `tp` | — | Spectate the active match or open the spectator teleport menu (`F`) |
| `/uhc stats [player]` · `top` · `history` | — | View player stats, ELO leaderboard, or recent match history |
| `/uhc scenarios [toggle <name>]` | `simpleuhc.host` (toggle) | List or toggle scenarios (`cutclean`, `hasteyboys`) |
| `/uhc host` | `simpleuhc.host` | Open the 27-slot Host Configuration GUI |
| `/uhc start [force]` · `stop` · `skip` | `simpleuhc.host` | Start, stop, or advance the current match phase |
| `/uhc mode <solo\|duo\|trio\|squad\|to2..8>` | `simpleuhc.host` | Switch team mode between matches |
| `/uhc size <350x350\|500x500\|750x750\|dm <r>>` | `simpleuhc.host` | Configure Overworld border/pre-gen radius or Deathmatch radius |
| `/uhc crate <addhand\|list\|remove\|spawn>` | `simpleuhc.admin` | Manage supply crate loot (saves exact `ItemEdit` items) |
| `/uhc stats reset <player>` | `simpleuhc.admin` | Reset a player's competitive stats |
| `/uhc setlobby` · `setdeathmatch` | `simpleuhc.admin` | Save lobby spawn or custom Deathmatch arena center |
| `/uhc npc <create\|remove> [name]` | `simpleuhc.admin` | Create or remove the FancyNpcs + FancyHolograms queue NPC |
| `/uhc holo <create <type>\|remove <name>>` | `simpleuhc.admin` | Create or remove Top-10 holograms (`elo`, `wins`, `kills`, `deaths`, `kdr`, `streak`) |
| `/uhc reload` · `debug [prewarm]` | `simpleuhc.admin` / `staff` | Reload configs or inspect/pre-warm the standby world |
| `/team <create\|invite\|accept\|leave\|kick\|chat\|info>` | — | Team & party management (aliases: `/party`, `/tc`) |
| `/staff [vanish\|alerts\|tp\|inv]` | `simpleuhc.staff` | Staff mode, vanish, ore alerts, teleport, and inventory snapshot |

### Permissions

| Node | Default | Scope |
| :--- | :--- | :--- |
| `simpleuhc.admin` | `op` | Full administrative access (includes `host` and `staff`) |
| `simpleuhc.host` | `op` | Match host controls, `/uhc host`, mode, size, scenarios |
| `simpleuhc.staff` | `op` | Staff mode, vanish, ore alerts, spectator/inventory tools |
| `simpleuhc.queue.priority` | `false` | Priority queue slot when the match queue is full |

---

## Placeholders (PlaceholderAPI)

| Group | Placeholders |
| :--- | :--- |
| **Match** | `%uhc_phase%` `%uhc_status%` `%uhc_mode%` `%uhc_players%` `%uhc_queue%` `%uhc_max%` `%uhc_alive%` `%uhc_alive_teams%` `%uhc_time%` `%uhc_border%` `%uhc_border_diameter%` `%uhc_scenarios%` `%uhc_in_match%` |
| **Player** | `%uhc_kills%` `%uhc_elo%` `%uhc_wins%` `%uhc_total_kills%` `%uhc_deaths%` `%uhc_kdr%` `%uhc_winrate%` `%uhc_streak%` |
| **Team** | `%uhc_team%` `%uhc_team_number%` `%uhc_team_color%` `%uhc_team_tag%` |
| **Leaderboard** | `%uhc_top_<elo\|wins\|kills\|deaths\|kdr\|streak>_<1-10>_<name\|value>%` |

---

## Integrations

### TAB
To keep TAB active in your lobby while letting SimpleUHC manage in-match Tablist, nametags, and overhead HP, add this condition to `header-footer`, `tablist-name-formatting`, `scoreboard-teams`, `playerlist-objective`, and `belowname-objective` in `plugins/TAB/config.yml`:

```yaml
disable-condition: "%uhc_in_match%=true"
```

### FancyNpcs & FancyHolograms
- `/uhc npc create [name]` spawns a clickable queue NPC (`/uhc toggle`) paired with a live status hologram.
- `/uhc holo create <elo|wins|kills|deaths|kdr|streak>` spawns a Top-10 leaderboard hologram backed by async cached snapshots.

### Custom Deathmatch Arena
Build your arena in any `Worlds` world, stand at the center, and run `/uhc setdeathmatch`. Original blocks are protected from breaking, burning, and explosions; player-placed blocks, liquids, cobblestone/obsidian, and dropped items are restored automatically after each match (and recovered automatically on unclean shutdown via `arena-restore.dat`).

### Discord Webhooks
Set `discord.enabled: true` and `discord.webhook-url` in `config.yml` to post non-blocking match start and winner embeds.

---

## Storage, Developer API & Web Dashboard

### SQLite & MySQL / MariaDB
SimpleUHC defaults to zero-config SQLite (`storage.type: sqlite` in WAL mode). For multi-server Velocity networks, set `storage.type: mysql` and configure `storage.mysql.*` in `config.yml`.

### Public Java API
Retrieve the service from Bukkit's `ServicesManager`:

```java
SimpleUhcApi uhc = Bukkit.getServicesManager().load(SimpleUhcApi.class);
```

Listen to region-safe lifecycle events under `dev.simpleuhc.api.event`:
- `UhcMatchStartEvent`
- `UhcPhaseChangeEvent`
- `UhcPlayerEliminateEvent`
- `UhcMatchEndEvent`

### Web Stats Dashboard

Two zero-dependency deployment modes are included:

1. **Built-in Dashboard (Jexactyl / Pterodactyl extra port):** Set `web-dashboard.enabled: true` and `web-dashboard.port: <your-extra-port>` in `config.yml`, then run `/uhc reload`. Serves live match status, Top-25 leaderboards, player lookup, and match history directly from a bounded off-thread HTTP server with 15s response caching.
2. **Standalone Dashboard ([`web-dashboard/`](web-dashboard/README.md)):** Run completely outside the JVM using Python 3 stdlib (~15 MB RAM) against SQLite WAL (`?mode=ro`) or MySQL:

```bash
python3 web-dashboard/server.py --db /path/to/plugins/SimpleUHC/simpleuhc.db --port 8080
```

---

## Build & Test

```bash
./gradlew build
./gradlew test
```

Output JAR: `build/libs/SimpleUHC-1.0.jar`

## License

[AGPL-3.0](LICENSE)
