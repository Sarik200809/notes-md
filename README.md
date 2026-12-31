# Notes MD

> **This branch is the NeoForge 1.21.1 port.** The text below describes the Fabric version: on NeoForge, Fabric API and Mod Menu are not needed, and settings are under Mods → Notes MD → Config.

**Notes MD is a modified fork of [Notes](https://github.com/MattCzyr/Notes) by ChaosTheDude / MattCzyr**, distributed under the [Creative Commons Attribution-NonCommercial ShareAlike 4.0 International License (CC BY-NC-SA 4.0)](https://creativecommons.org/licenses/by-nc-sa/4.0/legalcode) — non-commercial use, attribution, and ShareAlike apply.

Notes MD is a clientside Minecraft mod that provides a fully functional in-game notepad with Obsidian-flavored Markdown, Mermaid diagrams, vault sync, and a pinned HUD sidebar.

Downloads are published on [GitHub Releases](https://github.com/Sarik200809/notes-md/releases). For the original upstream Notes mod, see [CurseForge](https://www.curseforge.com/minecraft/mc-mods/notes) and [Modrinth](https://modrinth.com/mod/notes).

## Features

- **In-game notepad** — press **N** (rebindable under *Controls → Notes*) to open the note list, then create, view, edit, copy, delete and pin notes.
- **Scopes** — notes are *Global* (available everywhere), *Local* (per singleplayer world) or *Remote* (per server). They are stored as plain files under `.minecraft/notes/`.
- **Insert helpers** — the editor can insert your current biome, chunk and coordinates.
- **Markdown & Obsidian** — `.md` and `.txt` notes, rendered with Obsidian-flavored Markdown in the viewer, the editor preview and the pinned sidebar.
- **Works with Obsidian** — pick your vault in the settings and edit the same notes in Obsidian and Minecraft, with live updates. [How it works](#using-it-with-obsidian)
- **Mermaid diagrams** — rendered natively in-game, including in the pinned sidebar.
- **Pinned note sidebar** — pin a note to the HUD. While chat is open you can scroll and resize it with the mouse.

## Markdown support

| Category | Supported |
| --- | --- |
| Text | Headings, **bold**, *italic*, ~~strikethrough~~, `inline code`, ==highlights==, `#tags`, links, hard line breaks |
| Blocks | Block quotes, ordered/unordered lists, task lists (click a checkbox to toggle it), tables with column alignment, fenced code blocks, horizontal rules, `<details>`/`<summary>` |
| Obsidian | Callouts (`> [!note]`, foldable `> [!tip]-`), `[[wikilinks]]` with `#heading` / `#^block` anchors and aliases (with a Back history), `![[note]]` transclusion, `![[image.png]]` embeds, footnotes, YAML frontmatter (`hidden`, `collapsed` or `expanded`) |
| Math | `$inline$` and `$$block$$` LaTeX, converted to Unicode |
| Images | Local PNG/JPG/GIF/BMP embeds, scaled down to the size chosen in the settings. Images in Obsidian's attachments folder resolve by file name |

Files over 256 KB fall back to plain text.

### Mermaid

Code blocks fenced with ` ```mermaid ` are drawn as diagrams. If a diagram can't be parsed, it shows as a code block labelled `mermaid (code)`.

| Diagram | Notes |
| --- | --- |
| `flowchart` / `graph` | `TD`/`TB`/`BT`/`LR`/`RL`. Supports all common node shapes, solid/dotted/thick edges, edge labels, `A & B` chains, nested `subgraph`s, `classDef`/`class`/`:::` colors, Mermaid v11 edge IDs (`e1@-->`) and `<br>` line breaks. Long labels wrap at about 200 px |
| `sequenceDiagram` | Participants/actors with aliases, messages, notes, `autonumber`. `box`, `alt`, `par`, `loop` and similar blocks are flattened |
| `stateDiagram` / `stateDiagram-v2` | `[*]` start/end, transitions with labels, composite `state "Title" as X { }`, state descriptions, notes, `<<choice>>`, `direction` |
| `erDiagram` | Entities with attribute tables (`PK`/`FK`/`UK`), relationships with cardinality labels, identifying (`--`) and non-identifying (`..`) relationships |
| `architecture-beta` | Groups (nested with `in`), services with icons, junctions, `L/R/T/B` edges, `{group}` edges |
| `journey` | Title, sections, tasks with a 1–5 score and actors. Drawn as a vertical timeline |
| `mindmap` | Indentation-based tree with shapes. Drawn as an indented outline so it fits narrow widths |
| `pie` | Title and `showData`. Drawn as a percentage bar list |

Diagrams wider than the available space can be scrolled sideways with **Shift + mouse wheel** or by dragging their horizontal scrollbar (both in the viewer and in the pinned note).

## Pinned note sidebar

Pin a note from the note list to show it on the HUD. By default it sits at `pinnedNotePosition`. It also stays visible while chat is open, and then you can use the mouse on it:

| Action | Effect |
| --- | --- |
| Mouse wheel over the sidebar | Scroll the note |
| Drag the note's scrollbar | Scroll the note |
| Shift + mouse wheel over a diagram | Scroll the diagram sideways |
| Drag a wide diagram's scrollbar | Scroll the diagram sideways |
| Drag anywhere on the note body | Move the note to a new spot on screen |
| Drag the inner edge (the side facing the middle of the screen) | Change the width |
| Drag the bottom edge (top edge for `bottom_*` positions) | Change the height |
| Drag the dotted corner grip | Change both |

The new size and position are saved to `pinnedWidthScale` / `pinnedHeightScale` / `pinnedNoteX` / `pinnedNoteY` in `notes_md.json` when you let go. The note keeps the configured size whether chat is open or closed. When chat is closed, a scrollbar shows that the note has more content, and the note keeps the position you last scrolled to. To put it back in one of the fixed spots, change **Position** under *Settings → Pinned Note*.

## Using it with Obsidian

There is no plugin, account or sync involved. An Obsidian vault is a folder of Markdown files, and Notes MD opens that same folder. Whatever you write in one is simply there in the other.

### Connect your vault

1. Open the note list (**N**) and click **Settings**, then **Obsidian**.
2. Your vaults are listed under **Your vaults**. Click **Use** next to the one you want. If it is missing, open it in Obsidian once, or type its folder under **Folder**.
3. Click **Save**. The vault's notes now show up in the note list, marked *(Global)*.

You can also point **Folder** at a folder inside your vault, such as `My Vault/Games/Minecraft`, so that only those notes show up in the game. Links from there to the rest of the vault then don't work. Any other folder of `.md` or `.txt` files works too, even without Obsidian. **Disconnect** goes back to `.minecraft/notes/global` and doesn't delete anything.

### What goes where

- **Global** notes are the vault's notes, including all subfolders. Hidden folders such as `.obsidian` and `.trash` are skipped.
- **Local** (one world) and **Remote** (one server) notes stay in `.minecraft/notes/` and never end up in the vault. In a world, a new note is Local until you turn on **Global** in the editor.
- **New notes** go into the folder set in Obsidian under *Files and links → Default location for new notes*. Set **Folder for new notes** in the game to use a different one. The editor shows the full path before you save.
- **Images** are found anywhere in the vault, or in the attachments folder set in Obsidian.
- **Deleted notes** are moved to the vault's `.trash` folder, where you can get them back. Only if Obsidian is set to *Permanently delete* are they gone for good. (Obsidian's *system trash* option also ends up in `.trash`, because the game can't use the system trash.)

### Editing in both at once

- Changes saved in Obsidian show up in the game right away: in the list, in an open note and in the pinned note. This needs **Live updates**, which is on by default.
- If a note changes on disk while you are editing it in the game, the editor says **Changed on disk** and lets you choose between **Reload** and **Keep mine**. Nothing is overwritten without asking.
- Files are written in one step, so Obsidian never sees half a note.
- **Open in Obsidian** in the note viewer jumps to the same note in Obsidian.

### Links

`[[Note]]`, `[[Folder/Note]]`, `[[Note#Heading]]`, `[[Note|text]]` and `![[Note]]` work like in Obsidian, and **Back** returns to the note you came from. Clicking a link to a note that doesn't exist opens a new note, which is created where Obsidian would create it.

### What doesn't carry over

- Renaming a note in the game does not update the links to it. Rename it in Obsidian if other notes link to it.
- Community plugins (Dataview, Templater, Tasks, ...), themes, canvases and bases are not supported. Their code shows up as plain text.
- If the vault can't be found, for example because its drive isn't connected, the game tells you and uses `.minecraft/notes/global` until it is back.

Notes MD reads two of Obsidian's files: its list of vaults (`obsidian.json`) and the vault's `.obsidian/app.json`. It never changes them, and nothing leaves your computer.

## Settings

Click **Settings** in the note list, or the settings button in [Mod Menu](https://modrinth.com/mod/mod-menu) if you have it installed. Every option is explained on the page, and nothing changes until you click **Save**.

<details>
<summary>The settings file</summary>

The settings are stored in `.minecraft/config/notes_md.json`, with a comment next to each option. Edits to the file apply without restarting. If it has a mistake in it, the game tells you and leaves the file alone; changing a setting in the game then keeps your version as `notes_md.json.broken`. An existing `notes.json` from the original Notes mod is copied once on first launch.

| Option | Default | Description |
| --- | --- | --- |
| `dateFormat` | `M/d/yy h:mm a` | Timestamp format (Unicode CLDR) |
| `useInGameEditor` | `true` | Use the in-game editor instead of the system's default program |
| `useInGameViewer` | `true` | Use the in-game viewer instead of the system's default program |
| `pinnedNotePosition` | `center_right` | `top_left`, `top_right`, `center_left`, `center_right`, `bottom_left`, `bottom_right` (used when `pinnedNoteX` / `pinnedNoteY` are `-1`) |
| `pinnedNoteX` | `-1` | Custom horizontal position as a fraction of screen width, or `-1` for `pinnedNotePosition` |
| `pinnedNoteY` | `-1` | Custom vertical position as a fraction of screen height, or `-1` for `pinnedNotePosition` |
| `pinnedWidthScale` | `0.2` | Sidebar width as a fraction of the screen width |
| `pinnedHeightScale` | `1.0` | Maximum sidebar height (including padding) as a fraction of the screen height |
| `vaultPath` | `""` | Absolute path to an Obsidian vault or Markdown folder to use as the Global scope |
| `attachmentsPath` | `""` | Attachments folder override. Leave empty to auto-detect it from `.obsidian/app.json` |
| `newNoteFolder` | `""` | Folder for new Global notes, relative to `vaultPath`. Leave empty to use Obsidian's own setting |
| `newNoteExtension` | `md` | Extension for new notes (`md` or `txt`) |
| `renderMarkdown` | `true` | Render Markdown in the viewer and editor preview |
| `markdownInPinnedNote` | `true` | Render Markdown in the pinned sidebar |
| `renderImages` | `true` | Render embedded images in the viewer |
| `imagesInPinnedNote` | `true` | Render embedded images in the pinned sidebar |
| `maxImageSize` | `256` | Maximum image dimension in pixels (larger images are downscaled) |
| `imageCacheMB` | `16` | Texture cache budget for note images |
| `renderMermaid` | `true` | Render Mermaid diagrams in the viewer |
| `mermaidInPinnedNote` | `true` | Render Mermaid diagrams in the pinned sidebar |
| `frontmatterDisplay` | `collapsed` | `hidden`, `collapsed` or `expanded` |
| `watchFiles` | `true` | Live-reload notes, the vault, images and `notes_md.json` |

</details>

## Building

Requires JDK 25.

```sh
./gradlew build               # mod JAR + unit tests
./gradlew runClientGameTest   # starts the game, clicks through the mod, saves screenshots
```

The mod JAR is written to `build/libs/`, the screenshots to `build/run/clientGameTest/screenshots/`.

## License

Notes MD is a fork of [Notes](https://github.com/MattCzyr/Notes) by ChaosTheDude / MattCzyr and is available under the [Creative Commons Attribution-NonCommercial ShareAlike 4.0 International License](https://creativecommons.org/licenses/by-nc-sa/4.0/legalcode). The full license text is bundled in `LICENSE.md` and included in the mod JAR; non-commercial use, attribution to the original authors, and ShareAlike licensing of derivatives are required.
