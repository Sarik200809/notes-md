# Notes MD

**Notes MD is a modified fork of [Notes](https://github.com/MattCzyr/Notes) by ChaosTheDude / MattCzyr**, distributed under the [Creative Commons Attribution-NonCommercial ShareAlike 4.0 International License (CC BY-NC-SA 4.0)](https://creativecommons.org/licenses/by-nc-sa/4.0/legalcode) — non-commercial use, attribution, and ShareAlike apply.

Notes MD is a clientside Minecraft mod that provides a fully functional in-game notepad with Obsidian-flavored Markdown, Mermaid diagrams, vault sync, and a pinned HUD sidebar.

Downloads are published on [GitHub Releases](https://github.com/Sarik200809/notes-md/releases). For the original upstream Notes mod, see [CurseForge](https://www.curseforge.com/minecraft/mc-mods/notes) and [Modrinth](https://modrinth.com/mod/notes).

## Features

- **In-game notepad** — press **N** (rebindable under *Controls → Notes*) to open the note list, then create, view, edit, copy, delete and pin notes.
- **Scopes** — notes are *Global* (available everywhere), *Local* (per singleplayer world) or *Remote* (per server). They are stored as plain files under `.minecraft/notes/`.
- **Insert helpers** — the editor can insert your current biome, chunk and coordinates.
- **Markdown & Obsidian** — `.md` and `.txt` notes, rendered with Obsidian-flavored Markdown in the viewer, the editor preview and the pinned sidebar.
- **Obsidian vault sync** — point the Global scope at an Obsidian vault and edit the same notes from Obsidian and Minecraft with live reload.
- **Mermaid diagrams** — rendered natively in-game, including in the pinned sidebar.
- **Pinned note sidebar** — pin a note to the HUD. While chat is open you can scroll and resize it with the mouse.

## Markdown support

| Category | Supported |
| --- | --- |
| Text | Headings, **bold**, *italic*, ~~strikethrough~~, `inline code`, ==highlights==, `#tags`, links, hard line breaks |
| Blocks | Block quotes, ordered/unordered lists, task lists (click a checkbox to toggle it), tables with column alignment, fenced code blocks, horizontal rules, `<details>`/`<summary>` |
| Obsidian | Callouts (`> [!note]`, foldable `> [!tip]-`), `[[wikilinks]]` with `#heading` / `#^block` anchors and aliases (with a Back history), `![[note]]` transclusion, `![[image.png]]` embeds, footnotes, YAML frontmatter (`hidden`, `collapsed` or `expanded`) |
| Math | `$inline$` and `$$block$$` LaTeX, converted to Unicode |
| Images | Local PNG/JPG/GIF/BMP embeds, downscaled to `maxImageSize` and cached within `imageCacheMB`. Images in Obsidian's attachments folder resolve by file name |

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

The new size and position are saved to `pinnedWidthScale` / `pinnedHeightScale` / `pinnedNoteX` / `pinnedNoteY` in `notes_md.json` when you let go. The note keeps the configured size whether chat is open or closed. When chat is closed, a scrollbar shows that the note has more content, and the note keeps the position you last scrolled to. To go back to the anchor-based position, set `pinnedNoteX` and `pinnedNoteY` to `-1`.

## Obsidian vault sync

Set `vaultPath` to a folder inside an Obsidian vault (or any folder of Markdown files). That folder replaces the Global scope:

- Subfolders are included. Hidden folders such as `.obsidian` and `.trash` are skipped.
- Note bodies load only when a note is opened.
- New notes are created as `.md` by default (`newNoteExtension`) and saved as UTF-8 with atomic writes, so Obsidian never sees a half-written file. Notes in an older encoding (UTF-16, Windows-1252, Latin-1) can be read too, and become UTF-8 when saved.
- With `watchFiles` enabled, edits made in Obsidian (or any other editor) show up in-game straight away, including in the pinned sidebar and in embedded images. If a note changes on disk while you're editing it, the editor shows **Changed on disk** with **Reload** and **Keep mine** buttons.
- The attachments folder is read from the vault's `.obsidian/app.json` (`attachmentFolderPath`). You can override it with `attachmentsPath`.
- `notes_md.json` itself is also watched, so config edits apply without restarting. If the file has a mistake in it, the game tells you and leaves it alone; changing a setting in-game then keeps your version as `notes_md.json.broken`.

## Configuration

Settings live in `.minecraft/config/notes_md.json`. Each option has a comment next to it in the file. An existing `notes.json` is copied to `notes_md.json` once on first launch, and your notes in `.minecraft/notes/` are preserved unchanged. You can also change settings in-game using the **Settings** button on the note list, or through the optional **Mod Menu** config screen when [Mod Menu](https://modrinth.com/mod/mod-menu) is installed.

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

## Building

Requires JDK 25.

```sh
./gradlew build               # mod JAR + unit tests
./gradlew runClientGameTest   # starts the game, clicks through the mod, saves screenshots
```

The mod JAR is written to `build/libs/`, the screenshots to `build/run/clientGameTest/screenshots/`.

## License

Notes MD is a fork of [Notes](https://github.com/MattCzyr/Notes) by ChaosTheDude / MattCzyr and is available under the [Creative Commons Attribution-NonCommercial ShareAlike 4.0 International License](https://creativecommons.org/licenses/by-nc-sa/4.0/legalcode). The full license text is bundled in `LICENSE.md` and included in the mod JAR; non-commercial use, attribution to the original authors, and ShareAlike licensing of derivatives are required.
