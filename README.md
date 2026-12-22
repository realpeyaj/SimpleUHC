<div align="center">

# SimpleUHC

Region-threaded UHC plugin for **Haybale / Canvas 26.3** (Java 25).

[![Minecraft 26.3](https://img.shields.io/badge/Minecraft-26.3-dc2626?style=flat-square)](https://uhc.peyaj.lol)
[![Platform](https://img.shields.io/badge/Platform-Canvas%20%7C%20Folia-2563eb?style=flat-square)](https://canvasmc.io)
[![Java 25](https://img.shields.io/badge/Java-25-ea580c?style=flat-square)](https://adoptium.net)
[![License](https://img.shields.io/badge/License-AGPL--3.0-16a34a?style=flat-square)](LICENSE)

[Website](https://uhc.peyaj.lol) · [Live Stats](https://stats.peyaj.lol) · [Discord](https://discord.gg/aXMhvyhZAE)

</div>

---

### Core

| System | Behavior |
| :--- | :--- |
| **Modes & Teams** | Solo to `To8`, `/team` banner GUI with Open/Private lock, leader party queue/leave sync |
| **Worlds** | Async pre-warmed standby worlds, seed & structure checks, Always Day/Clear, safe land scatter |
| **Scenarios** | `CutClean`, `HasteyBoys`, `OreBoost` (+75% cave veins), `AutoLapis` — toggleable in `/uhc host` |
| **Combat & Rules** | Golden Heads, Beacon Supply Crates, configurable Max Health / Natural Regen / Hunger Drain |
| **Deathmatch** | Custom arena (`/uhc setdeathmatch`), tree-safe spawns, build cap, auto block restore + crash recovery |
| **HUD & Chat** | Queued lobby items, 5–1 title countdowns, match-only scoreboard, isolated lobby/match/spectator chat & tab |
| **Stats** | Async SQLite (WAL) or MySQL/MariaDB, ELO/KDR/streaks, Discord webhooks, outbound GitHub Gist sync |

### Setup

1. Drop `SimpleUHC-1.0.jar` into `plugins/` and start the server.
2. Run `/uhc setlobby` at your lobby spawn.
3. *(Optional)* Run `/uhc setdeathmatch` at your custom arena center.
4. *(Optional)* Run `/uhc npc create` and `/uhc holo create elo`. Configure live via `/uhc host`.

### Commands

| Command | Scope | Action |
| :--- | :--- | :--- |
| `/uhc join` · `leave` · `toggle` | Player | Queue or forfeit |
| `/uhc spectate` · `tp` | Player | Spectate or teleport menu (`F`) |
| `/uhc stats [player]` · `top` · `history` | Player | Stats, leaderboards, recent games |
| `/team` · `/party` · `/tc` | Player | Team banner GUI, invites, lock, team chat |
| `/uhc host` | `simpleuhc.host` | Match settings GUI (mode, size, health, regen, hunger, scenarios) |
| `/uhc start [force]` · `stop` · `skip` | `simpleuhc.host` | Control match lifecycle |
| `/uhc mode <solo\|to2..8>` · `size <r\|dm r>` | `simpleuhc.host` | Set team size or world/arena radius |
| `/uhc scenarios [toggle <id>]` | `simpleuhc.host` | Toggle scenarios |
| `/uhc crate <addhand\|list\|remove\|spawn>` | `simpleuhc.admin` | Manage supply crate loot |
| `/uhc setlobby` · `setdeathmatch` · `reload` | `simpleuhc.admin` | Set spawns or reload config |
| `/uhc resetstats confirm` | `simpleuhc.admin` | Wipe all stats & match history |
| `/uhc npc` · `holo` · `debug [prewarm]` | `simpleuhc.admin` | FancyNpcs, FancyHolograms, diagnostics |
| `/staff [vanish\|alerts\|tp\|inv]` | `simpleuhc.staff` | Moderation tools & ore alerts |

<details>
<summary><strong>Permissions, Placeholders, Integrations & API</strong></summary>

#### Permissions
`simpleuhc.admin` (`op`) · `simpleuhc.host` (`op`) · `simpleuhc.staff` (`op`) · `simpleuhc.queue.priority` (`false`)

#### PlaceholderAPI
- **Match:** `%uhc_phase%` `%uhc_status%` `%uhc_mode%` `%uhc_players%` `%uhc_queue%` `%uhc_max%` `%uhc_alive%` `%uhc_alive_teams%` `%uhc_time%` `%uhc_border%` `%uhc_scenarios%` `%uhc_in_match%`
- **Player:** `%uhc_kills%` `%uhc_elo%` `%uhc_wins%` `%uhc_total_kills%` `%uhc_deaths%` `%uhc_kdr%` `%uhc_winrate%` `%uhc_streak%`
- **Team:** `%uhc_team%` `%uhc_team_number%` `%uhc_team_color%` `%uhc_team_tag%`
- **Top 10:** `%uhc_top_<elo|wins|kills|deaths|kdr|streak>_<1-10>_<name|value>%`

#### TAB
Add `disable-condition: "%uhc_in_match%=true"` under `header-footer`, `tablist-name-formatting`, `scoreboard-teams`, `playerlist-objective`, and `belowname-objective` in `plugins/TAB/config.yml`.

#### Discord & Stats Sync
- **Discord:** Set `discord.webhook-url` in `config.yml`.
- **Static Web Stats:** Enable `web-dashboard.gist-sync` with `gist-id` and `github-token` in `config.yml`.

#### Java API
```java
SimpleUhcApi uhc = Bukkit.getServicesManager().load(SimpleUhcApi.class);
```
Events (`dev.simpleuhc.api.event`): `UhcMatchStartEvent`, `UhcPhaseChangeEvent`, `UhcPlayerEliminateEvent`, `UhcMatchEndEvent`.

</details>

### Build

```bash
./gradlew test shadowJar
```
Output: `build/libs/SimpleUHC-1.0.jar`
