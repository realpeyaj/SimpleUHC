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
| **Persistence** | SQLite in WAL mode + HikariCP + in-memory cache flushed asynchronously. Tracks ELO, wins, kills, deaths, KDR, and win streaks. |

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
| `/uhc join` / `leave` / `toggle` | — | Join, leave, or toggle match queue |
| `/uhc spectate` | — | Spectate the active match |
| `/uhc vote [scenario]` | `simpleuhc.vote` | Open the 1-row vote GUI or toggle a vote |
| `/uhc scenarios [toggle <name>]` | `simpleuhc.host` (toggle) | List or toggle scenarios |
| `/uhc start [force]` / `stop` | `simpleuhc.host` | Start or stop a match |
| `/uhc stats [player]` / `top` | — | View ELO stats and leaderboard |
| `/uhc setlobby` / `spawnnpc` / `reload` | `simpleuhc.admin` | Save lobby spawn, spawn FancyNpcs join NPC, or reload |
| `/uhc debug` | `simpleuhc.staff` | Inspect live phase, world, queue, and border state |
| `/team <create\|invite\|accept\|leave\|chat\|info>` | — | Team management when `queue.team-size > 1` |
| `/staff [vanish\|alerts\|tp\|inv]` | `simpleuhc.staff` | Staff mode, vanish, ore alerts, region-safe TP and snapshot inspect |

## Scenarios

Pure vanilla UHC by default (`scenarios.default-enabled: []`). Optional QoL scenarios via config, host toggle, or lobby vote GUI:

`cutclean` · `hasteyboys` · `timber`

## Placeholders (PlaceholderAPI)

`%uhc_phase%` `%uhc_status%` `%uhc_mode%` `%uhc_players%` `%uhc_time%` `%uhc_alive%` `%uhc_queue%` `%uhc_max%` `%uhc_border%` `%uhc_border_diameter%` `%uhc_scenarios%` `%uhc_kills%` `%uhc_elo%` `%uhc_wins%` `%uhc_total_kills%` `%uhc_deaths%` `%uhc_kdr%` `%uhc_streak%` `%uhc_in_match%` `%uhc_team%` `%uhc_team_number%` `%uhc_team_color%` `%uhc_team_tag%`

### Lobby NPC (FancyNpcs + FancyHolograms)

Stand where you want the queue NPC in your lobby and run `/uhc spawnnpc [name]`. It creates a `FancyNpcs` NPC wired to `/uhc toggle` and a live `FancyHolograms` display showing `%uhc_mode%`, `%uhc_players%/%uhc_max%`, and `%uhc_status%`.

### Using Alongside TAB

To keep TAB active in your lobby while letting SimpleUHC take over Tablist and Nametags inside UHC matches, add `disable-condition: "%uhc_in_match%=true"` to `header-footer`, `tablist-name-formatting`, and `scoreboard-teams` in `plugins/TAB/config.yml`.

## Configuration

Every timer, border stage, pre-generation setting, scatter parameter, scenario default, Golden Head effect, ELO constant, scoreboard layout, sound cue, and MiniMessage string is configurable in `config.yml` and `messages.yml`.

## License

[AGPL-3.0](LICENSE)
