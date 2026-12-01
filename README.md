# YouTubeLive

A lightweight, production-ready **Paper 26.2 & Paper 26.3** plugin for automatic YouTube live-stream detection, clickable chat announcements, a paginated streamer GUI, and **LuckPerms + PlaceholderAPI (TAB)** integration — compiled into a single `.jar` using pure Paper & Adventure APIs (no NMS, no `CraftBukkit`, no reflection).

## Compatibility
- **Server:** Paper **26.2** and **26.3** (`api-version: '26.2'`)
- **Java:** **JDK 25**
- **Optional Hooks (`softdepend`):** `LuckPerms`, `PlaceholderAPI` (for `TAB`, chat plugins, etc.)

## Features
- **Zero-Quota YouTube Detection:** Asynchronously polls each streamer's `/live` page (`https://www.youtube.com/@handle/live` or `/channel/UC.../live`) using Java's built-in `HttpClient` — no YouTube Data API key or quota burn.
- **Disconnect-Safe:** Auto-detected streams remain active if a streamer crashes or disconnects on Minecraft while still live on YouTube. Manual `/live` sessions include a configurable 5-minute (`300s`) reconnect grace period.
- **Announcements & Reminders:**
  - Instant server-wide Adventure MiniMessage announcement with clickable `ClickEvent.openUrl` + `HoverEvent.showText` and optional sound.
  - Per-streamer **25-minute** recurring reminder (`reminder-interval-minutes: 25`) with automatic cleanup when the stream ends, `/live off` runs, or the plugin disables/reloads.
- **Interactive Streamer GUI (`/streams` / `/live gui`):**
  - Displays player heads (`SkullMeta#setOwningPlayer`) with `setEnchantmentGlintOverride(true)` for live streamers.
  - Clicking a head closes the GUI and sends a clickable chat link to their live stream (or channel if offline).
- **LuckPerms & TAB Integration:**
  - Safely adds/removes a `yt-live` group or temporary prefix node (`UserManager#modifyUser`, works offline too) without overwriting existing ranks.
  - Registers PlaceholderAPI placeholders: `%youtubelive_tag%`, `%youtubelive_status%`, `%youtubelive_url%`, `%youtubelive_name%`, `%youtubelive_is_live%`, `%youtubelive_live_count%`.

## Commands & Permissions
| Command | Description | Permission |
| --- | --- | --- |
| `/live setchannel <url\|@handle>` | Link your YouTube channel for auto-detection & GUI | `youtubelive.use` |
| `/live <display_name> [stream_url]` | Manually start/update live mode immediately | `youtubelive.use` |
| `/live off` | Stop live mode and clear tags/timers | `youtubelive.use` |
| `/streams` or `/live gui` | Open the interactive streamers GUI | *(none — all players)* |
| `/live reload` | Reload `config.yml` and `data.yml` safely | `youtubelive.admin` |

## Building
Requires **JDK 25** and **Maven**:
```bash
mvn -B clean package
```
The compiled plugin jar is output to `target/YouTubeLive-1.0.0.jar`.

## LuckPerms & TAB Setup
1. **LuckPerms:** By default (`luckperms.mode: group`, `create-group-if-missing: true`), the plugin creates the `yt-live` group automatically with the `[LIVE on YT]` suffix (leaving your rank prefix like `Admin` intact). Or create it manually:
   ```text
   /lp creategroup yt-live
   /lp group yt-live meta setsuffix 1000 " &c[&fLIVE on YT&c]"
   ```
   *(Prefer direct user suffix without a group? Set `luckperms.mode: meta-suffix` in `config.yml`.)*
   Grant streamers `youtubelive.use` and admins `youtubelive.admin`.
2. **TAB (`plugins/TAB/groups.yml`):** Append `%youtubelive_tag%` to `tabsuffix` and `tagsuffix` in `_DEFAULT_` (and any group overrides) so it renders as `Admin Lords_Pranjal [LIVE on YT]`:
   ```yaml
   _DEFAULT_:
     tabprefix: "%luckperms-prefix%"
     tagprefix: "%luckperms-prefix%"
     tabsuffix: "%youtubelive_tag%"
     tagsuffix: "%youtubelive_tag%"
     customtabname: "%player%"
     customtagname: "%player%"
   ```
   Then run `/tab reload`.
