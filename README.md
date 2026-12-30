# Notes MD

Notes MD is a clientside Fabric mod for Minecraft 26.3 that provides an in-game Markdown notepad with Obsidian vault sync, native Mermaid diagram rendering, inline images, and an interactive pinned HUD sidebar.

## Features

- **In-game notepad** — press **N** (rebindable under *Controls → Notes MD*) to open the note list, then create, view, edit, copy, delete, and pin notes.
- **Scopes** — organize notes as *Global* (available everywhere), *Local* (per singleplayer world), or *Remote* (per multiplayer server), stored as plain files under `.minecraft/notes/`.
- **Insert helpers** — insert your current biome, chunk, and coordinates straight into the editor.
- **Obsidian-flavored Markdown** — `.md` and `.txt` notes rendered in the viewer, editor preview, and pinned HUD.
- **Live Obsidian vault sync** — point Notes MD at your Obsidian vault (or any folder of Markdown files) to read and edit the exact same files with live updates.
- **Mermaid diagrams** — native in-game layout and rendering for flowcharts, sequence diagrams, state diagrams, ER diagrams, architecture diagrams, user journeys, mindmaps, and pie charts.
- **Interactive pinned HUD** — pin a note on screen; while chat is open, scroll, drag to reposition, or resize from any of the **4 corners** or edges.
- **Mod Menu integration** — open the full settings screen from the note list or via [Mod Menu](https://modrinth.com/mod/mod-menu).

## Markdown support

| Category | Supported |
| --- | --- |
| Text | Headings, **bold**, *italic*, ~~strikethrough~~, `inline code`, ==highlights==, `#tags`, links, hard line breaks |
| Blocks | Block quotes, ordered/unordered lists, interactive task lists (click a checkbox to toggle it), tables with column alignment, fenced code blocks, horizontal rules, `<details>`/`<summary>` |
| Obsidian | Callouts (`> [!note]`, foldable `> [!tip]-`), `[[wikilinks]]` with `#heading` / `#^block` anchors and aliases (plus navigation Back history), `![[note]]` transclusion, `![[image.png]]` embeds, footnotes, YAML frontmatter (`hidden`, `collapsed`, or `expanded`) |
| Math | `$inline$` and `$$block$$` LaTeX converted to Unicode |
| Images | Local PNG, JPG, GIF, and BMP embeds scaled to your configured limit; images in Obsidian's attachments folder resolve by file name |

Files larger than 256 KB fall back to plain text.

### Mermaid

Code blocks fenced with ```` ```mermaid ```` are rendered as diagrams. Unrecognized or malformed diagrams fall back to a code block labelled `mermaid (code)`.

| Diagram | Notes |
| --- | --- |
| `flowchart` / `graph` | `TD`/`TB`/`BT`/`LR`/`RL`, common node shapes, solid/dotted/thick edges, edge labels, `A & B` chains, nested `subgraph`s, `classDef`/`class`/`:::` styling, Mermaid v11 edge IDs (`e1@-->`), and `<br>` line breaks |
| `sequenceDiagram` | Participants/actors with aliases, messages, notes, `autonumber`; `box`, `alt`, `par`, and `loop` blocks are flattened |
| `stateDiagram` / `stateDiagram-v2` | `[*]` start/end, labelled transitions, composite `state "Title" as X { }`, state descriptions, notes, `<<choice>>`, `direction` |
| `erDiagram` | Entities with attribute tables (`PK`/`FK`/`UK`), identifying (`--`) and non-identifying (`..`) relationships with cardinality labels |
| `architecture-beta` | Nested groups (`in`), services with icons, junctions, `L/R/T/B` edges, and `{group}` edges |
| `journey` | Title, sections, scored tasks (1–5), and actors rendered as a vertical timeline |
| `mindmap` | Indentation-based tree with node shapes rendered as an outline |
| `pie` | Title and `showData` rendered as a percentage bar list |

Wide diagrams can be scrolled horizontally with **Shift + mouse wheel** or by dragging their horizontal scrollbar, both in the viewer and in the pinned HUD.

## Pinned HUD

Pin a note from the note list to keep it visible on screen. While the chat screen is open, you can interact with it directly using the mouse:

| Action | Effect |
| --- | --- |
| Mouse wheel over the HUD / drag its vertical scrollbar | Scroll the note |
| Shift + mouse wheel over a diagram / drag its horizontal scrollbar | Scroll the diagram sideways |
| Drag the note body | Reposition the HUD anywhere on screen |
| Drag any of the **4 corners** | Resize width and height while keeping the opposite corner anchored |
| Drag the inner side edge or top/bottom edge | Resize width or height independently |

Position and size are saved automatically to `pinnedNoteX`, `pinnedNoteY`, `pinnedWidthScale`, and `pinnedHeightScale` in `config/notes_md.json`. To snap back to a preset anchor, choose a position under *Settings → Pinned Note*.

## Using with an Obsidian vault

Notes MD works directly on the files in your vault—no plugin, account, or sync server required.

1. Open the note list (**N**), click **Settings**, and open the **Obsidian** tab.
2. Select a detected vault under **Your vaults** or enter a folder path under **Folder**.
3. Click **Save**. The vault's notes appear under the *Global* scope.

- **Global** notes are stored in `.minecraft/notes/global` by default, or in your connected Obsidian vault (including subfolders, skipping hidden dot-folders like `.obsidian` and `.trash`).
- **Local** (`.minecraft/notes/local/<world>`) and **Remote** (`.minecraft/notes/remote/<server>`) notes stay inside `.minecraft/notes/`.
- **Live updates** watch your vault, attachments folder, note folders, and `config/notes_md.json` so edits made in Obsidian appear immediately. If a note changes on disk while you are editing it in-game, the editor warns you and lets you choose **Reload** or **Keep mine**.
- **Trash** moves deleted vault notes to `.trash` unless Obsidian is configured to delete permanently.

## Configuration

Settings can be edited in-game via **Settings** in the note list or through Mod Menu, or directly in `.minecraft/config/notes_md.json`.

<details>
<summary>Config options in <code>config/notes_md.json</code></summary>

| Option | Default | Description |
| --- | --- | --- |
| `dateFormat` | `M/d/yy h:mm a` | Timestamp format (Unicode CLDR) |
| `useInGameEditor` | `true` | Use the in-game editor instead of the system's default program |
| `useInGameViewer` | `true` | Use the in-game viewer instead of the system's default program |
| `pinnedNotePosition` | `center_right` | Preset HUD anchor: `top_left`, `top_right`, `center_left`, `center_right`, `bottom_left`, `bottom_right` |
| `pinnedNoteX` | `-1.0` | Custom horizontal position (`0.0`–`1.0`), or `-1.0` to use `pinnedNotePosition` |
| `pinnedNoteY` | `-1.0` | Custom vertical position (`0.0`–`1.0`), or `-1.0` to use `pinnedNotePosition` |
| `pinnedWidthScale` | `0.2` | Pinned HUD width as a fraction of screen width |
| `pinnedHeightScale` | `1.0` | Maximum pinned HUD height as a fraction of screen height |
| `vaultPath` | `""` | Path to an Obsidian vault or Markdown folder used as the Global scope |
| `attachmentsPath` | `""` | Optional attachments folder override (auto-detected from `.obsidian/app.json` when empty) |
| `newNoteFolder` | `""` | Folder for new Global notes relative to `vaultPath` (uses Obsidian's setting when empty) |
| `newNoteExtension` | `md` | Extension for newly created notes (`md` or `txt`) |
| `renderMarkdown` | `true` | Render Markdown in the viewer and editor preview |
| `markdownInPinnedNote` | `true` | Render Markdown in the pinned HUD |
| `renderImages` | `true` | Render inline images in the viewer |
| `imagesInPinnedNote` | `true` | Render inline images in the pinned HUD |
| `maxImageSize` | `256` | Maximum pixel dimension for loaded images (`16`–`2048`) |
| `imageCacheMB` | `16` | Texture cache budget in megabytes (`1`–`512`) |
| `renderMermaid` | `true` | Render Mermaid diagrams in the viewer |
| `mermaidInPinnedNote` | `true` | Render Mermaid diagrams in the pinned HUD |
| `frontmatterDisplay` | `collapsed` | YAML frontmatter display mode: `hidden`, `collapsed`, or `expanded` |
| `watchFiles` | `true` | Live-reload notes, vault changes, images, and `config/notes_md.json` |

</details>

## Building from source

Requires JDK 25.

```sh
./gradlew build               # build mod JAR and run unit tests
./gradlew test                # run JUnit unit tests
./gradlew runClientGameTest   # run Fabric client game tests and capture screenshots
```

Built JARs are written to `build/libs/` and client game test screenshots to `build/run/clientGameTest/screenshots/`.

## License

Notes MD is licensed under the **GNU Lesser General Public License v3.0 or later** (`LGPL-3.0-or-later`). See [LICENSE](LICENSE) for the full text.
