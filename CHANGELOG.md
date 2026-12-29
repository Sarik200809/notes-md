## Version 2.4.0 (Notes MD fork launch, unreleased)
### Fabric 26.3
- Forked as **Notes MD** (`notes_md`, `notes-md`) with attribution to the original [Notes](https://github.com/MattCzyr/Notes) mod by ChaosTheDude / MattCzyr (CC BY-NC-SA 4.0)
- Added an in-game settings page with an explanation for every option, also available through **Mod Menu**
- Added a vault picker: vaults known to Obsidian are found automatically and connected with one click
- New notes go to the folder set in Obsidian, or to one chosen in the settings (`newNoteFolder`)
- Added an **Open in Obsidian** button to the note viewer
- Notes deleted from an Obsidian vault go to its `.trash` folder, unless Obsidian is set to delete permanently
- Added a warning when the connected vault can't be found
- Added automatic one-time config migration from `notes.json` to `notes_md.json`; `.minecraft/notes/` is preserved unchanged
- Added path-traversal protection to note, image, and attachment resolution
- Bundled `LICENSE.md` in the mod JAR and added a mod icon (`assets/notes_md/icon.png`)
- Added a tag-triggered GitHub Release workflow that publishes the mod JAR with `SHA256SUMS.txt`
- Added Obsidian-flavored Markdown rendering in the note viewer, editor preview, and pinned HUD (headings, inline styles, highlights, tags, callouts, tasks with click-to-toggle, tables, code blocks, LaTeX math, footnotes, `<details>`, YAML frontmatter, wikilinks with Back history, note transclusion, local images, and Mermaid flowchart/sequence/state/ER/architecture/journey/mindmap/pie diagrams)
- Added support for reading `.md` and `.txt` notes with `.md` default for new notes, UTF-8 encoding, and atomic saves
- Added `vaultPath` config option to point the Global scope at an Obsidian vault recursively (skipping dot-folders) with lazy body loading
- Added live hot-reload file watching (`NotesWatcher`) for notes, images, and `notes_md.json` with conflict detection in the editor
- The pinned note sidebar can be scrolled (mouse wheel, scrollbar drag, Shift+wheel for wide diagrams) and resized by dragging its inner edge or corner grip while chat is open
- Mermaid diagrams now render in the pinned note by default (`mermaidInPinnedNote`)
- Embedded images now render in the pinned note by default (`imagesInPinnedNote`)
- Cached parsed/laid-out documents and file metadata to reduce per-frame HUD and GUI overhead
- Added drag-to-move for the pinned note body, persisted as `pinnedNoteX` / `pinnedNoteY` in `notes_md.json`
- Added mouse dragging for Mermaid diagram horizontal scrollbars (Shift + wheel still works)
- Leaving the editor with Esc or Cancel now asks before discarding changes
- The editor stays open and shows a message when a note can't be saved
- Fixed notes with a dot in the title being blanked by Reload, and renamed when saved
- Titles can contain dots, so "v1.3" is no longer saved as "v1_3"
- Fixed links such as `[[Folder/Note]]` creating a note called `Folder_Note`
- Fixed notes that aren't UTF-8 showing up empty and being overwritten when saved
- Fixed notes moving to the top folder when Global was switched off and on again
- Fixed titles longer than 32 characters being cut off in the editor
- Fixed a mistake in `notes_md.json` resetting every setting
- Fixed the system editor and viewer options, which never opened anything
- Fixed the Settings button covering Pin in small windows, and settings text boxes looking empty
- Removed the `wrapNote` option, which did nothing
- The mod no longer starts next to the original Notes mod, which it replaces
- Made resize handles larger and easier to spot, and kept the configured sidebar size when chat is closed

## Version 3.2.0
### NeoForge 26.3, 26.2
- Updated to NeoForge 26.3
- Updated to NeoForge 26.2
- Fixed global notes changing to local after saving
- Fixed local notes on LAN or realms servers sometimes not persisting between sessions
- Added Tatar translations

## Version 2.3.0
### Fabric 26.3, 26.2
- Updated to Fabric 26.3
- Updated to Fabric 26.2
- Fixed global notes changing to local after saving
- Fixed local notes on LAN or realms servers sometimes not persisting between sessions
- Added Tatar translations

## Version 3.1.0
### NeoForge 26.1
- Updated to NeoForge 26.1
- Fixed various issues with the note edit box
- Pinned notes will now always stay at the top of the notes list
- Added Turkish translations

## Version 2.2.0
### Fabric 26.1
- Updated to Fabric 26.1
- Fixed various issues with the note edit box
- Pinned notes will now always stay at the top of the notes list
- Added Turkish translations

## Version 3.0.1
### NeoForge 1.21.11, 1.21.10, 1.21.8, 1.21.7, 1.21.6, 1.21.5, 1.21.4, 1.21.3, 1.21.1, 1.21
- Updated to NeoForge 1.21.11
- Updated to NeoForge 1.21.10
- Updated to NeoForge 1.21.8
- Updated to NeoForge 1.21.7
- Updated to NeoForge 1.21.6
- Updated to NeoForge 1.21.5
- Updated to NeoForge 1.21.4
- Updated to NeoForge 1.21.3
- Updated to NeoForge 1.21.1
- Updated to NeoForge 1.21
- Fixed bug that caused local notes to be saved globally

## Version 2.1.1
### Fabric 1.21.11, 1.21.10, 1.21.8, 1.21.7, 1.21.6, 1.21.5, 1.21.4, 1.21.3, 1.21.1, 1.21
- Updated to Fabric 1.21.11
- Updated to Fabric 1.21.10
- Updated to Fabric 1.21.8
- Updated to Fabric 1.21.7
- Updated to Fabric 1.21.6
- Updated to Fabric 1.21.5
- Updated to Fabric 1.21.4
- Updated to Fabric 1.21.3
- Updated to Fabric 1.21.1
- Updated to Fabric 1.21
- Fixed bug that caused local notes to be saved globally

## Version 1.3.1
### Forge 1.21.5, 1.21.4, 1.21.3, 1.21.1, 1.21
- Updated to Forge 1.21.5
- Updated to Forge 1.21.4
- Updated to Forge 1.21.3
- Updated to Forge 1.21.1
- Updated to Forge 1.21
- Fixed bug that caused local notes to be saved globally

## Version 3.0.0
### NeoForge 1.20.6, 1.20.5
- Updated to NeoForge 1.20.6
- Updated to NeoForge 1.20.5

## Version 1.3.0
### Forge 1.20.6, 1.20.4, 1.20.3, 1.20.2, 1.20.1, 1.20, 1.19.4
- Updated to Forge 1.20.6
- Updated to Forge 1.20.4
- Updated to Forge 1.20.3
- Updated to Forge 1.20.2
- Updated to Forge 1.20.1
- Updated to Forge 1.20
- Fixed pinned notes not respecting configured maximum width and height
- Fixed crash that occurred rarely when clicking the insert biome button
- Fixed text spilling off right side of note body background
- Adjusted button positions in note selection and edit GUI's
- Note body will no longer lose focus after clicking the insert biome, coordinates, or chunk buttons

## Version 2.1.0
### Fabric 1.20.6, 1.20.4, 1.20.3, 1.20.2, 1.20.1, 1.20, 1.19.4
- Updated to Fabric 1.20.6
- Updated to Fabric 1.20.4
- Updated to Fabric 1.20.3
- Updated to Fabric 1.20.2
- Updated to Fabric 1.20.1
- Updated to Fabric 1.20
- Fixed pinned notes not respecting configured maximum width and height
- Fixed crash that occurred rarely when clicking the insert biome button
- Fixed text spilling off right side of note body background
- Fixed button color not changing when hovered
- Adjusted button positions in note selection and edit GUI's
- Note body will no longer lose focus after clicking the insert biome, coordinates, or chunk buttons

## Version 1.2.6
### Forge 1.19.4
- Updated to Forge 1.19.4
- Fixed pinned note background opacity not matching chat opacity

## Version 2.0.1
### Fabric 1.19.4
- Updated to Fabric 1.19.4
- Fixed pinned note background opacity not matching chat opacity

## Version 2.0.0
### Fabric 1.19.3, 1.19.2
- Updated to Fabric 1.19.3
- Updated to Fabric 1.19.2

## Version 1.2.5
### Forge 1.19.3, 1.19.2, 1.19.1, 1.19
- Updated to Forge 1.19.3
- Updated to Forge 1.19.2
- Updated to Forge 1.19.1
- Made compatible with Forge 41.0.64 or higher

## Version 1.2.4
### Forge 1.19.1, 1.19, 1.18.2, 1.18.1, 1.17.1
- Updated to Forge 1.19.1
- Updated to Forge 1.19
- Updated to Forge 1.18.2
- Updated to Forge 1.18.1
- Updated to Forge 1.17.1
- Fixed incorrect scroll direction when trying to scroll down
- Added Indonesian translations

## Version 1.2.3
### Forge 1.16.5, 1.16.4
- Updated to Forge 1.16.5
- Fixed issue that caused servers to be marked as incompatible when mod is not installed on server
- Allowed mod to be installed on servers without crashing

## Version 1.2.2
### Forge 1.16.4
- Fixed a bug that prevented phrases from being translated when using English localization

## Version 1.2.1
### Forge 1.16.4
- Updated to Forge 1.16.4
- Added Swedish translations

## Version 1.2.0
### Forge 1.15.2, 1.14.4, 1.13.2
- Added a "pinned" indicator next to the pinned note in the note selection GUI
- Automatically size note text field based on GUI height
- Fixed a HeadlessException when trying to open a note in the system text editor or viewer on an unsupported system
- Updated to Forge 1.15.2
- Updated to Forge 1.14.4
- Updated to Forge 1.13.2

## Version 1.1.1
### Forge 1.12, 1.11.2, 1.10.2, 1.7.10
- Updated to Forge 1.12
- Fixed FileNotFoundException after editing a pinned note
- Fixed StringIndexOutOfBoundsException when attempting to copy an empty selection

## Version 1.1.0
### Forge 1.11.2, 1.10.2, 1.7.10
- Added the ability to tab from title field to text field
- Added a config field to set the HUD position of a pinned note
- Fixed IndexOutOfBoundsException when ending a selection on an empty line

## Version 1.0.1
### Forge 1.11.2, 1.10.2, 1.7.10
- Fixed NPE that occurred when opening the Notes GUI on some multiplayer servers
- Fixed pinned note not being unpinned upon deletion
- Fixed notes being loaded if the left side of its list entry is clicked

## Version 1.0.0
### Forge 1.11.2, 1.11, 1.10.2, 1.7.10
- Initial release
