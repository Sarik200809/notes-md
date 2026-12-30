package dev.sarik.notesmd.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

class NoteTreeModelTest {

	private static NoteTreeModel.Item<String> note(String folder, String title, long lastModified) {
		return new NoteTreeModel.Item<>(folder, title, false, lastModified, title);
	}

	private static NoteTreeModel.Item<String> pinned(String folder, String title, long lastModified) {
		return new NoteTreeModel.Item<>(folder, title, true, lastModified, title);
	}

	/** One line per row, indented by depth: "> Name (count)" closed, "v Name (count)" open, "Title". */
	private static List<String> draw(List<NoteTreeModel.TreeRow<String>> rows) {
		List<String> lines = new ArrayList<>();
		for (NoteTreeModel.TreeRow<String> row : rows) {
			switch (row) {
				case NoteTreeModel.FolderRow<String> folder -> lines.add("  ".repeat(folder.depth())
						+ (folder.collapsed() ? "> " : "v ") + folder.displayName() + " (" + folder.noteCount() + ")");
				case NoteTreeModel.NoteRow<String> line -> lines.add("  ".repeat(line.depth()) + line.payload());
			}
		}
		return lines;
	}

	private static final List<NoteTreeModel.Item<String>> FARMS = List.of(
			note("", "Todo", 5),
			note("Farms/Iron", "Golems", 3),
			note("Farms/Gold", "Portal", 4),
			note("Farms", "Overview", 2),
			note("Bases", "Home", 1));

	@Test
	void withoutFoldersTheListIsFlatPinnedFirstThenNewest() {
		List<NoteTreeModel.Item<String>> items = List.of(
				note("", "Old", 1), note("", "New", 3), pinned("", "Pinned", 2));

		assertEquals(List.of("Pinned", "New", "Old"), draw(NoteTreeModel.build(items, Set.of("Old"), false)));
		assertTrue(NoteTreeModel.build(List.<NoteTreeModel.Item<String>>of(), Set.of(), false).isEmpty());
	}

	@Test
	void foldersComeFirstFromAToZWithRecursiveCounts() {
		assertEquals(List.of(
				"v Bases (1)",
				"  Home",
				"v Farms (3)",
				"  v Gold (1)",
				"    Portal",
				"  v Iron (1)",
				"    Golems",
				"  Overview",
				"Todo"), draw(NoteTreeModel.build(FARMS, Set.of(), false)));
	}

	@Test
	void folderOrderIgnoresCaseButKeepsBothSpellings() {
		List<NoteTreeModel.Item<String>> items = List.of(
				note("beta", "b", 1), note("Alpha", "a", 1), note("Beta", "B", 1));

		assertEquals(List.of("v Alpha (1)", "  a", "v Beta (1)", "  B", "v beta (1)", "  b"),
				draw(NoteTreeModel.build(items, Set.of(), false)));
	}

	@Test
	void notesInAFolderArePinnedFirstThenNewest() {
		List<NoteTreeModel.Item<String>> items = List.of(
				note("A", "Old", 1), note("A", "New", 3), pinned("A", "Pinned", 2));

		assertEquals(List.of("v A (3)", "  Pinned", "  New", "  Old"), draw(NoteTreeModel.build(items, Set.of(), false)));
	}

	@Test
	void folderRowsCarryTheirFullPath() {
		List<NoteTreeModel.TreeRow<String>> rows = NoteTreeModel.build(FARMS, Set.of(), false);

		assertEquals(new NoteTreeModel.FolderRow<String>("Farms/Gold", "Gold", 1, false, 1), rows.get(3));
	}

	@Test
	void aClosedFolderHidesItsFoldersAndNotes() {
		assertEquals(List.of("v Bases (1)", "  Home", "> Farms (3)", "Todo"),
				draw(NoteTreeModel.build(FARMS, Set.of("Farms"), false)));
		assertEquals(List.of("v Bases (1)", "  Home", "v Farms (3)", "  > Gold (1)", "  v Iron (1)", "    Golems",
				"  Overview", "Todo"), draw(NoteTreeModel.build(FARMS, Set.of("Farms/Gold"), false)));
	}

	@Test
	void forceExpandShowsTheContentOfClosedFolders() {
		assertEquals(draw(NoteTreeModel.build(FARMS, Set.of(), false)),
				draw(NoteTreeModel.build(FARMS, Set.of("Farms", "Farms/Gold", "Bases"), true)));
	}

	@Test
	void aSmallWorkspaceStartsOpen() {
		assertEquals(Set.of(), NoteTreeModel.computeDefaultCollapsed(
				List.of(note("A/B", "one", 1), note("C", "two", 1), note("D", "three", 1)), null, null));

		List<NoteTreeModel.Item<String>> manyNotesNoFolder = new ArrayList<>();
		for (int i = 0; i < 40; i++) {
			manyNotesNoFolder.add(note("", "n" + i, i));
		}
		assertEquals(Set.of(), NoteTreeModel.computeDefaultCollapsed(manyNotesNoFolder, "", ""));
	}

	@Test
	void manyFoldersStartClosedExceptTheWayToTheKeptOnes() {
		List<NoteTreeModel.Item<String>> items = List.of(
				note("Farms/Iron", "a", 1), note("Bases", "b", 1), note("Redstone/Doors", "c", 1), note("Journal", "d", 1));

		assertEquals(Set.of("Farms", "Bases", "Redstone", "Journal"),
				NoteTreeModel.computeDefaultCollapsed(items, "", null));
		assertEquals(Set.of("Bases", "Journal"),
				NoteTreeModel.computeDefaultCollapsed(items, "Farms/Iron/", "Redstone\\Doors"));
	}

	@Test
	void manyNotesInOneFolderStartClosed() {
		List<NoteTreeModel.Item<String>> items = new ArrayList<>();
		for (int i = 0; i < 14; i++) {
			items.add(note("Big", "n" + i, i));
		}
		assertEquals(Set.of(), NoteTreeModel.computeDefaultCollapsed(items, "", ""));

		items.add(note("", "root", 0));
		assertEquals(Set.of("Big"), NoteTreeModel.computeDefaultCollapsed(items, "", ""));
	}

	@Test
	void emptyExtraFolderAppearsWithCountZero() {
		assertEquals(List.of("v Farms (0)", "Todo"), draw(NoteTreeModel.build(
				List.of(note("", "Todo", 5)), Set.of("Farms"), Set.of(), false)));
	}

	@Test
	void nestedEmptyExtraFoldersCreateIntermediateParents() {
		assertEquals(List.of("v A (0)", "  v B (0)", "    v C (0)"), draw(NoteTreeModel.build(
				List.<NoteTreeModel.Item<String>>of(), Set.of("A/B/C"), Set.of(), false)));
	}

	@Test
	void emptyAndPopulatedExtraFoldersMergeCleanly() {
		assertEquals(List.of(
				"v Bases (1)",
				"  Home",
				"v Farms (3)",
				"  v Empty (0)",
				"  v Gold (1)",
				"    Portal",
				"  v Iron (1)",
				"    Golems",
				"  Overview",
				"Todo"), draw(NoteTreeModel.build(FARMS, Set.of("Farms/Iron", "Farms/Empty", "Bases"), Set.of(), false)));
		// Null extraFolders behaves like the 3-arg build; blank/slashed extras are normalized.
		assertEquals(draw(NoteTreeModel.build(FARMS, Set.of(), false)),
				draw(NoteTreeModel.build(FARMS, null, Set.of(), false)));
		assertEquals(List.of("v A (0)", "  v B (0)"), draw(NoteTreeModel.build(
				List.<NoteTreeModel.Item<String>>of(), Set.of("  /A//B/ ", ""), Set.of(), false)));
		// A collapsed empty folder still shows (with count 0) but no children.
		assertEquals(List.of("> Farms (0)", "Todo"), draw(NoteTreeModel.build(
				List.of(note("", "Todo", 5)), Set.of("Farms/Sub"), Set.of("Farms"), false)));
	}

	@Test
	void computeDefaultCollapsedRespectsExtraFolders() {
		List<NoteTreeModel.Item<String>> items = List.of(note("Farms/Iron", "a", 1));
		// One item folder + three empty folders = four folders: the workspace starts closed.
		assertEquals(Set.of("Bases", "Journal", "Redstone"), NoteTreeModel.computeDefaultCollapsed(
				items, Set.of("Bases", "Journal", "Redstone/Doors"), "Farms/Iron", null));
		assertEquals(Set.of("Farms", "Bases", "Journal", "Redstone"), NoteTreeModel.computeDefaultCollapsed(
				items, Set.of("Bases", "Journal", "Redstone/Doors"), null, null));
		// Empty folders alone (no notes at all) also collapse cleanly.
		assertEquals(Set.of("A", "B", "C", "D"), NoteTreeModel.computeDefaultCollapsed(
				List.of(), Set.of("A", "B", "C", "D"), null, null));
		// A small workspace with a few empty folders still starts open.
		assertEquals(Set.of(), NoteTreeModel.computeDefaultCollapsed(
				items, Set.of("Bases"), null, null));
	}

	@Test
	void normalizeFolderCleansSlashesAndSpaces() {
		assertEquals("", NoteTreeModel.normalizeFolder(null));
		assertEquals("", NoteTreeModel.normalizeFolder("   "));
		assertEquals("", NoteTreeModel.normalizeFolder("/"));
		assertEquals("A/B", NoteTreeModel.normalizeFolder("A/B/"));
		assertEquals("A/B", NoteTreeModel.normalizeFolder("  \\A\\\\B\\ "));
		assertEquals("A/B", NoteTreeModel.normalizeFolder("//A///B//"));
		assertEquals("A", NoteTreeModel.normalizeFolder("A/ /"));
		assertEquals("Iron Farms/Old ones", NoteTreeModel.normalizeFolder("Iron Farms/Old ones"));
		assertEquals("A", new NoteTreeModel.Item<>("/A/", "t", false, 0, "t").folder());
	}

	@Test
	void ancestorPathsListsEveryLevel() {
		assertEquals(List.of("A", "A/B", "A/B/C"), NoteTreeModel.ancestorPaths("A/B/C"));
		assertEquals(List.of("A", "A/B"), NoteTreeModel.ancestorPaths("\\A\\B\\"));
		assertEquals(List.of(), NoteTreeModel.ancestorPaths(""));
		assertEquals(List.of(), NoteTreeModel.ancestorPaths(null));
	}

}
