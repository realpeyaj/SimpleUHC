<div align="center">
  <img src="https://uhc.peyaj.lol/logo.png" alt="UHC ROYALE" width="72" />
  <br /><br />
  <a href="https://github.com/realpeyaj/UHCRoyale"><img src="https://tr7zw.github.io/uikit/social_buttons_icon/Github-Button-64.png" alt="GitHub" width="44" /></a>
  &nbsp;
  <a href="https://discord.gg/aXMhvyhZAE"><img src="https://tr7zw.github.io/uikit/social_buttons_icon/Discord-Button-64.png" alt="Discord" width="44" /></a>
  <br /><br />
  <p><strong>UHC ROYALE</strong> is a competitive UHC plugin built for Paper, Purpur, Haybale, and Canvas 26.x.</p>
</div>

<table>
  <tr>
    <td width="50%" valign="top">
      <strong>Modes &amp; Banner Teams</strong><br />
      Run Solo to To8 matches with colored banner slots, Open/Private locks, and leader party sync via <code>/team</code>.
    </td>
    <td width="50%" valign="top">
      <strong>Pre-Warmed Standby Worlds</strong><br />
      Generate validated Always-Day match worlds with safe land scatter and async unload via <code>/uhc debug prewarm</code>.
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <strong>Live Host Controls</strong><br />
      Configure mode, border radius, max health, natural regen, hunger drain, and scenarios using <code>/uhc host</code>.
    </td>
    <td width="50%" valign="top">
      <strong>Scenarios &amp; Supply Crates</strong><br />
      Includes CutClean, HasteyBoys, OreBoost, AutoLapis, Golden Heads, and Beacon Crates in <code>config.yml</code>.
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <strong>Custom Deathmatch Arena</strong><br />
      Tree-safe spawns, protected terrain, build caps, and crash-safe block restoration across <code>MC 26.x</code>.
    </td>
    <td width="50%" valign="top">
      <strong>Staff Tools &amp; Web Stats</strong><br />
      Vanish, player freeze, clickable ore alerts, staff chat, Discord webhooks, and Gist sync under <code>uhcroyale.staff</code>.
    </td>
  </tr>
</table>

<details>
<summary><strong>Quick Setup (Paper / Haybale / Canvas)</strong></summary>

<br />

**Requirements:** Paper, Purpur, Haybale, or Canvas `26.x`, Java `25+` (optional: PlaceholderAPI, TAB, Worlds, FancyNpcs, FancyHolograms).

1. Drop `UHCRoyale-1.0.jar` into your server's `plugins/` folder and restart.
2. Stand at your lobby spawn and run `/uhc setlobby` (and `/uhc setdeathmatch` at your arena center if using a custom arena).
3. Edit `plugins/UHCRoyale/config.yml` if needed, run `/uhc reload`, and open `/uhc host` to verify settings.

*Full configuration, TAB integration, PlaceholderAPI, and Java API docs are hosted at [uhc.peyaj.lol/docs](https://uhc.peyaj.lol/docs).*

</details>

<details>
<summary><strong>Commands</strong></summary>

<br />

| Command | Description | Permission |
| :--- | :--- | :--- |
| `/uhc join \| leave \| spectate \| stats` | Queue, forfeit, spectate, or view stats | — |
| `/team [gui \| lock \| coords \| chat]` | Banner team GUI, privacy lock, coords ping, team chat | — |
| `/uhc host \| start \| pause \| stop \| skip` | Open Host GUI or control match lifecycle | `uhcroyale.host` |
| `/uhc mode \| size \| scenarios` | Change team size, border radius, or scenarios | `uhcroyale.host` |
| `/uhc setlobby \| setdeathmatch \| crate \| resetstats` | Configure spawns, crate loot, or wipe stats | `uhcroyale.admin` |
| `/staff [vanish \| alerts \| tp \| inv \| freeze \| chat]` | Staff mode, vanish, freeze, inspect, ore alerts | `uhcroyale.staff` |
| `/sc [message]` | Toggle or send messages in staff chat | `uhcroyale.staff` |
| `/uhc reload` | Reload plugin configuration and messages | `uhcroyale.admin` |

</details>

<br />

<p align="center">
  <a href="https://uhc.peyaj.lol/docs"><img src="https://img.shields.io/badge/Docs-Documentation-dc2626?style=for-the-badge&logo=gitbook&logoColor=white&labelColor=141816" alt="Docs" /></a>
  &nbsp;
  <a href="https://stats.peyaj.lol"><img src="https://img.shields.io/badge/Stats-Live%20Leaderboard-dc2626?style=for-the-badge&logo=chartdotjs&logoColor=white&labelColor=141816" alt="Live Stats" /></a>
  &nbsp;
  <a href="https://faststats.dev/project/uhc-royale"><img src="https://img.shields.io/endpoint?url=https%3A%2F%2Fapi.faststats.dev%2Fv0%2Fshields%2Fuhc-royale%3Fmetric%3Dservers%26icon%3D1%26color%3Ddc2626&style=for-the-badge&labelColor=141816" alt="FastStats Servers" /></a>
</p>

<p align="center">
  <a href="https://faststats.dev/project/uhc-royale/dashboards/minecraft-plugin">
    <picture>
      <source media="(prefers-color-scheme: light)" srcset="https://faststats.dev/embed/default:dc001448-e9af-44c0-9fde-4e5ca45491d1:servers-and-players.svg?w=960&h=340&theme=light" />
      <img src="https://faststats.dev/embed/default:dc001448-e9af-44c0-9fde-4e5ca45491d1:servers-and-players.svg?w=960&h=340&theme=dark" alt="Servers &amp; Players" />
    </picture>
  </a>
</p>
