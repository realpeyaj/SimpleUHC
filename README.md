# SimpleUHC

![Minecraft 26.3](https://img.shields.io/badge/Minecraft-26.3-2ea44f?style=flat-square)
![Platform](https://img.shields.io/badge/Platform-Haybale%20%7C%20Canvas%20%7C%20Folia-d9943b?style=flat-square)
![Java 25](https://img.shields.io/badge/Java-25-007396?style=flat-square)
![License](https://img.shields.io/github/license/realpeyaj/SimpleUHC?style=flat-square)

A lightweight, region-threaded competitive UHC plugin built for **Haybale / Canvas 26.3**.

Designed for public competitive servers that run back-to-back matches without restarting the JVM.

## Architecture

| Subsystem | Implementation |
| :--- | :--- |
| **World Lifecycle** | Ephemeral worlds created on `GlobalRegionScheduler`, `0,0` biome-checked, async chunk pre-generation, unloaded with Canvas `unloadWorldAsync(world, false, cb)` and deleted off-thread. Works alongside [Worlds](https://modrinth.com/plugin/worlds-1). |
| **World Border** | Multi-stage smooth shrinking via native `WorldBorder#changeSize(diameter, ticks)` with configurable pauses and optional Nether evacuation. |
| **Threading** | Native `folia-supported: true` using `GlobalRegionScheduler`, `RegionScheduler`, `EntityScheduler`, `AsyncScheduler`, `teleportAsync`, and `isOwnedByCurrentRegion` checks. |
| **Scoreboard & SFX** | Per-player Adventure sidebar (`NumberFormat.blank()` hides red score numbers) with customizable icons and subtle vanilla sound cues. |
| **Persistence** | SQLite (WAL mode) or optional MySQL/MariaDB via HikariCP + in-memory cache flushed asynchronously. Tracks ELO, wins, kills, deaths, KDR, win streaks, and match history. |

## Requirements

- **Server:** Haybale 26.3 or Canvas 26.3
- **Java:** 25+
- **Optional:** PlaceholderAPI (`2.12.3+`), TAB, LuckPerms, GrimAC + PacketEvents, [Worlds](https://modrinth.com/plugin/worlds-1)

## Build & Test

```bash
./gradlew build
```

Shaded plugin JAR: `build/libs/SimpleUHC-1.0.jar`

```bash
./gradlew test
```

## Commands

| Command | Permission | Description |
| :--- | :--- | :--- |
| `/uhc join` / `leave` / `toggle` | — | Join, leave/forfeit, or toggle queue |
| `/uhc spectate` / `tp` | — | Spectate the active match or open the spectator teleport menu |
| `/uhc scenarios [toggle <name>]` | `simpleuhc.host` (toggle) | List or toggle scenarios |
| `/uhc host` | `simpleuhc.host` | Open the 27-slot Host Config GUI |
| `/uhc start [force]` / `stop` / `skip` | `simpleuhc.host` | Start, stop, or advance match phase |
| `/uhc mode <solo\|duo\|trio\|squad\|to2..8>` | `simpleuhc.host` | Switch UHC team mode live between matches |
| `/uhc size <350x350\|500x500\|750x750> [pregen]` | `simpleuhc.host` | Set UHC world radius (`±blocks`) and pre-gen radius |
| `/uhc crate <addhand\|list\|remove\|spawn>` | `simpleuhc.admin` | Manage beacon supply crate loot (supports `ItemEdit` items) |
| `/uhc stats [player\|reset <player>]` / `top` / `history` | `simpleuhc.admin` (reset) | View ELO/win-rate stats, leaderboard, or recent match history |
| `/uhc setlobby` / `setdeathmatch` | `simpleuhc.admin` | Save lobby spawn or custom Deathmatch arena center |
| `/uhc npc <create\|remove> [name]` | `simpleuhc.admin` | Create or remove FancyNpcs + FancyHolograms queue NPC |
| `/uhc holo <create <type>\|remove <name>>` | `simpleuhc.admin` | Spawn or remove Top-10 FancyHolograms leaderboards (`elo`, `wins`, `kills`, `deaths`, `kdr`, `streak`) |
| `/uhc reload` / `debug [prewarm]` | `simpleuhc.admin` / `staff` | Reload config or inspect/prewarm standby world |
| `/team <create\|invite\|accept\|leave\|chat\|info>` | — | Team management when `queue.team-size > 1` |
| `/staff [vanish\|alerts\|tp\|inv]` | `simpleuhc.staff` | Staff mode, vanish, ore alerts, region-safe TP and snapshot inspect |

## Scenarios

Enabled by default (toggleable via config or `/uhc scenarios toggle`):

`cutclean` · `hasteyboys`

## Placeholders (PlaceholderAPI)

`%uhc_phase%` `%uhc_status%` `%uhc_mode%` `%uhc_players%` `%uhc_time%` `%uhc_alive%` `%uhc_alive_teams%` `%uhc_queue%` `%uhc_max%` `%uhc_border%` `%uhc_border_diameter%` `%uhc_scenarios%` `%uhc_kills%` `%uhc_elo%` `%uhc_wins%` `%uhc_total_kills%` `%uhc_deaths%` `%uhc_kdr%` `%uhc_winrate%` `%uhc_streak%` `%uhc_in_match%` `%uhc_team%` `%uhc_team_number%` `%uhc_team_color%` `%uhc_team_tag%` `%uhc_top_<elo|wins|kills|deaths|kdr|streak>_<1-10>_<name|value>%`

### Custom Deathmatch Arena

Build your arena in a `Worlds` world, stand at its center, and run `/uhc setdeathmatch`. Original arena blocks are protected from breaking, burning, and explosions; player-placed blocks, water/lava, cobblestone/obsidian, and dropped items are tracked and automatically cleared after every match with zero restarts.

### Lobby NPC (FancyNpcs + FancyHolograms)

Stand where you want the queue NPC in your lobby and run `/uhc npc create [name]` (or `/uhc npc remove [name]` to delete both NPC and hologram). It creates a `FancyNpcs` NPC wired to `/uhc toggle` and a live `FancyHolograms` display showing `%uhc_mode%`, `%uhc_players%/%uhc_max%`, and `%uhc_status%`.

### Using Alongside TAB

To keep TAB active in your lobby while letting SimpleUHC take over Tablist and Nametags inside UHC matches, add `disable-condition: "%uhc_in_match%=true"` to `header-footer`, `tablist-name-formatting`, `scoreboard-teams`, `playerlist-objective`, and `belowname-objective` in `plugins/TAB/config.yml`.

### Developer API & Web Dashboard

- **Public Java API:** Look up `dev.simpleuhc.api.SimpleUhcApi` via `Bukkit.getServicesManager().load(SimpleUhcApi.class)` to read live match state, teams, stats, and match history, or listen to `UhcMatchStartEvent`, `UhcPhaseChangeEvent`, `UhcPlayerEliminateEvent`, and `UhcMatchEndEvent`.
- **Storage Backend:** Defaults to zero-config SQLite (`storage.type: sqlite`). Set `storage.type: mysql` and configure `storage.mysql.*` in `config.yml` for shared MySQL/MariaDB setups.
- **Web Stats Dashboard:** Standalone read-only web UI in [`web-dashboard/`](web-dashboard/README.md) powered by Python 3 stdlib (runs outside the JVM with zero impact on server TPS/RAM).

## Configuration

Every timer, border stage, pre-generation setting, scatter parameter, scenario default, Golden Head effect, ELO constant, scoreboard layout, sound cue, and MiniMessage string is configurable in `config.yml` and `messages.yml`.

## License

[AGPL-3.0](LICENSE)
