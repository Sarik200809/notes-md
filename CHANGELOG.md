# Changelog

## 1.0.0+mc26.3

Initial release of **Notes MD** for Fabric on Minecraft 26.3.

### Highlights
- **Transparent floating Workspace** with a searchable collapsible folder tree and inline Markdown reader, **+ New** and **New folder** buttons, visible empty folders, drag-and-drop note organization (onto folders or back to root), and right-click folder actions (**New note**, **New folder**, **Rename**, **Delete**).
- **Native recursive folders** across `.minecraft/notes/global/`, `local/<world>/`, and `remote/<server>/` for non-Obsidian users, alongside Global, Local, and Remote scopes opened with **N** (*Controls → Notes MD*).
- **Obsidian-style Live Preview editor** rendering Markdown inline while typing, with a raw **Source** toggle, compact folder selector, formatting toolbar, **+ Coords** / **+ Chunk** / **+ Biome** insert helpers, and a default save-to-Obsidian toggle when a vault is connected.
- **Obsidian-flavored Markdown rendering** in the Workspace reader, Live Preview editor, and pinned HUD: headings, formatting, highlights, tags, tables, callouts, interactive task checkboxes, `<details>`/`<summary>`, footnotes, YAML frontmatter, LaTeX-to-Unicode math, `[[wikilinks]]` with history, transclusions, and inline local images.
- **Native Mermaid diagram rendering** supporting flowcharts (including Mermaid v11 edge IDs, `classDef`, and nested subgraphs), sequence diagrams, state diagrams, ER diagrams, `architecture-beta` diagrams, user journeys, mindmaps, and pie charts.
- **Live Obsidian vault integration** with vault auto-detection, subfolder scoping (`vaultSubfolder` / **Only show one folder** + **Pick folder**), live file watching, conflict detection (`Reload` / `Keep mine`), atomic saves, `.trash` support, and `Open in Obsidian`.
- **Upgraded interactive pinned HUD** with scrolling while chat is open, drag-to-move with snap-back docking (**Shift** to bypass), 4-corner and all-4-edge resizing with the opposite edge anchored, double-click edge/corner to fit, preserved scroll position on reflow, smart word-aware table column wrapping, and horizontal diagram scrolling.
- **Settings UI & Mod Menu support** backed by `config/notes_md.json` with validation and broken-file backup protection.
