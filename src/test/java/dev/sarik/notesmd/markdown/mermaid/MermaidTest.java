package dev.sarik.notesmd.markdown.mermaid;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.sarik.notesmd.markdown.mermaid.MermaidDiagram.*;

class MermaidTest {

	private static final TextMeasurer FIXED_MEASURER = new TextMeasurer() {
		@Override
		public int width(String text) {
			return text == null ? 0 : text.length() * 6;
		}

		@Override
		public int lineHeight() {
			return 9;
		}
	};

	@Test
	void parsesAndLaysOutFlowchartAllDirectionsWithNoOverlaps() {
		String body = """
				  subgraph Farm [Iron Farm]
				    A[Villagers] & B(Zombie) --> C{Panic?}
				  end
				  C -->|Yes| D([Spawn Golem]) ==> E((Kill))
				  C -.->|No| F[(Wait)]
				  E --> A
				""";

		for (String dir : List.of("TD", "BT", "LR", "RL")) {
			Parsed parsed = MermaidParser.parse("flowchart " + dir + "\n" + body);
			Flowchart fc = assertInstanceOf(Flowchart.class, parsed);
			assertEquals(6, fc.nodes().size());
			assertEquals(1, fc.subgraphs().size());

			LayoutResult r1 = MermaidLayout.layout(fc, FIXED_MEASURER, 300);
			LayoutResult r2 = MermaidLayout.layout(fc, FIXED_MEASURER, 300);
			assertNotNull(r1);
			assertNotNull(r2);
			assertEquals(r1.debugNodeBoxes(), r2.debugNodeBoxes(), "Layout must be deterministic for " + dir);
			assertNoNodeOverlaps(r1.debugNodeBoxes());
			assertTrue(r1.width() > 0 && r1.height() > 0);
		}
	}

	@Test
	void parsesJourneyIntoSectionsAndLaysOutVertically() {
		String src = """
				journey
				    title Using Custom 3D Models on a Server
				    section Join & Resource Pack
				      Join the server on MC 26.3: 5: Player
				      Accept the server resource pack prompt: 5: Player, Server
				    section Pick & Preview a Model
				      Press G or run /menu: 5: Player
				      Preview 3D model and texture in front of you: 5: Player, Server
				    section Play & Customize
				      Adjust Self-Visibility and LOD in Settings: 4: Player
				""";
		Journey j = assertInstanceOf(Journey.class, MermaidParser.parse(src));
		assertEquals("Using Custom 3D Models on a Server", j.title());
		assertEquals(3, j.sections().size());
		JourneyTask first = j.sections().get(0).tasks().get(0);
		assertEquals("Join the server on MC 26.3", first.text());
		assertEquals(5, first.score());
		assertEquals(List.of("Player"), first.actors());
		assertEquals(List.of("Player", "Server"), j.sections().get(0).tasks().get(1).actors());
		assertEquals(4, j.sections().get(2).tasks().get(0).score());

		// Narrow sidebar width: everything must stay within the target width (text wraps instead).
		LayoutResult r = MermaidLayout.layout(j, FIXED_MEASURER, 130);
		assertNotNull(r);
		assertEquals(130, r.width());
		assertNoNodeOverlaps(r.debugNodeBoxes());
		for (TextDraw t : r.texts()) {
			assertTrue(t.x() + FIXED_MEASURER.width(t.text()) <= r.width(), "text overflows: " + t.text());
		}
	}

	@Test
	void parsesMindmapByIndentation() {
		String src = """
				mindmap
				  root((Model Menus & Commands))
				    Quick Key
				      G Key Quick Actions
				      Hub Menu
				    Slash Commands
				      /menu
				        Opens Hub Menu
				      /menu models
				        Opens Model Browser
				    Model Preview
				      Spawns 2.5 blocks ahead
				      Apply / Back / Cancel
				""";
		Mindmap mm = assertInstanceOf(Mindmap.class, MermaidParser.parse(src));
		assertEquals("Model Menus & Commands", mm.root().label());
		assertEquals(NodeShape.CIRCLE, mm.root().shape());
		assertEquals(3, mm.root().children().size());
		MindmapNode slash = mm.root().children().get(1);
		assertEquals("Slash Commands", slash.label());
		assertEquals(NodeShape.PLAIN, slash.shape());
		assertEquals("/menu", slash.children().get(0).label());
		assertEquals("Opens Hub Menu", slash.children().get(0).children().get(0).label());
		assertEquals("Spawns 2.5 blocks ahead", mm.root().children().get(2).children().get(0).label());

		LayoutResult r = MermaidLayout.layout(mm, FIXED_MEASURER, 140);
		assertNotNull(r);
		assertNoNodeOverlaps(r.debugNodeBoxes());
		assertEquals(12, r.debugNodeBoxes().size());
	}

	@Test
	void lowersStateDiagramWithCompositesNotesAndQuotedLabels() {
		String src = """
				stateDiagram-v2
				    [*] --> Idle : Spawn / Reset
				    Idle --> Walk : "query.ground_speed > 0.2"
				    Walk --> Idle : "query.ground_speed <= 0.1"
				    Sneak --> Idle : "!query.is_sneaking && ground_speed <= 0.1"

				    state "Emote Override Layer" as Emote {
				        [*] --> PlayingOnce : "once / extra_animation"
				        PlayingOnce --> Finished : "anim_time >= length"
				    }
				    Idle --> Emote

				    note right of Idle : Cross-fades via blend_transition;\\nHead falls back to player look
				""";
		Flowchart fc = assertInstanceOf(Flowchart.class, MermaidParser.parse(src));
		assertTrue(fc.nodes().stream().anyMatch(n -> n.id().equals("__start_root")));
		assertTrue(fc.nodes().stream().anyMatch(n -> n.id().equals("__start_Emote")));
		assertFalse(fc.nodes().stream().anyMatch(n -> n.id().equals("Emote")), "composite must not become a plain node");
		assertEquals(1, fc.subgraphs().size());
		assertEquals("Emote Override Layer", fc.subgraphs().get(0).title());
		assertTrue(fc.edges().stream().anyMatch(e -> e.label().equals("query.ground_speed > 0.2")));
		assertTrue(fc.edges().stream().anyMatch(e -> e.from().equals("Idle") && e.to().equals("__start_Emote")));
		FlowNode note = fc.nodes().stream().filter(n -> n.id().startsWith("__note_")).findFirst().orElseThrow();
		assertTrue(note.label().contains("\n"));

		LayoutResult r = MermaidLayout.layout(fc, FIXED_MEASURER, 300);
		assertNotNull(r);
		assertNoNodeOverlaps(r.debugNodeBoxes());
	}

	@Test
	void stateDescriptionsBecomeLabelsAndDirectionIsHonoured() {
		String src = """
				stateDiagram-v2
				    direction LR
				    state "Self Visibility" as SelfVis {
				        NO_HEAD : "NO_HEAD (Default) - Hides head/hat so your camera never clips"
				        FULL : "FULL - Renders your entire 3D model"
				    }
				    NO_HEAD --> FULL : "Switch in the menu settings"
				""";
		Flowchart fc = assertInstanceOf(Flowchart.class, MermaidParser.parse(src));
		assertEquals(Direction.LR, fc.direction());
		FlowNode noHead = fc.nodes().stream().filter(n -> n.id().equals("NO_HEAD")).findFirst().orElseThrow();
		assertTrue(noHead.label().startsWith("NO_HEAD (Default)"));
		assertEquals("SelfVis", noHead.subgraphId());
		LayoutResult r = MermaidLayout.layout(fc, FIXED_MEASURER, 300);
		assertNotNull(r);
		// Long labels wrap instead of producing a single enormous node
		for (NodeBox b : r.debugNodeBoxes()) {
			assertTrue(b.w() <= 200 + 20 + 14, "node too wide: " + b);
		}
	}

	@Test
	void lowersErDiagramToEntityNodes() {
		String src = """
				erDiagram
				    MODEL_DEFINITION ||--o{ BONE_NODE : contains
				    MODEL_DEFINITION ||--|| COMPILED_MODEL_PACK : compiles_to
				    PLAYER_MODEL_PROFILE }o--o| MODEL_DEFINITION : selects

				    MODEL_DEFINITION {
				        string id PK
				        float scale
				    }
				    BONE_NODE {
				        string name PK
				        vec3 pivot
				    }
				""";
		Flowchart fc = assertInstanceOf(Flowchart.class, MermaidParser.parse(src));
		assertEquals(4, fc.nodes().size());
		FlowNode model = fc.nodes().stream().filter(n -> n.id().equals("MODEL_DEFINITION")).findFirst().orElseThrow();
		assertEquals(NodeShape.ENTITY, model.shape());
		assertEquals("MODEL_DEFINITION\nid: string PK\nscale: float", model.label());
		assertTrue(fc.edges().stream().anyMatch(e -> e.label().equals("contains\n1 : 0..n")));
		assertTrue(fc.edges().stream().anyMatch(e -> e.label().equals("selects\n0..n : 0..1")));
		assertNotNull(MermaidLayout.layout(fc, FIXED_MEASURER, 300));
	}

	@Test
	void lowersArchitectureBetaToGroupedFlowchart() {
		String src = """
				architecture-beta
				group authors(disk)[Pack Authors]
				service pack_file(disk)[Unencrypted Resource Pack] in authors

				group host(server)[Purpur 26.3 Container]
				service pack_loader(server)[Pack Loader and Merger] in host
				service sqlite_db(database)[SQLite players.db] in host
				service packet_layer(server)[PacketEvents and Renderer] in host

				group client(internet)[Vanilla 26.3 Client]
				service dialog_ui(cloud)[Quick Actions G Dialog] in client

				pack_file:R --> L:pack_loader
				sqlite_db:T --> B:packet_layer
				pack_loader{group}:R --> L:packet_layer{group}
				dialog_ui:L <--> R:packet_layer
				""";
		Flowchart fc = assertInstanceOf(Flowchart.class, MermaidParser.parse(src));
		assertEquals(Direction.LR, fc.direction());
		assertEquals(5, fc.nodes().size());
		assertEquals(3, fc.subgraphs().size());
		FlowNode db = fc.nodes().stream().filter(n -> n.id().equals("sqlite_db")).findFirst().orElseThrow();
		assertEquals(NodeShape.CYLINDER, db.shape());
		assertEquals("SQLite players.db", db.label());
		assertTrue(fc.edges().stream().anyMatch(e -> e.from().equals("packet_layer") && e.to().equals("dialog_ui") && e.arrowEnd() && e.arrowStart()));
		LayoutResult r = MermaidLayout.layout(fc, FIXED_MEASURER, 300);
		assertNotNull(r);
		assertNoNodeOverlaps(r.debugNodeBoxes());
	}

	/** A "{group}" suffix on an edge endpoint is a modifier, not a node name, so it must not create a phantom node. */
	@Test
	void architectureGroupEdgesDoNotCreatePhantomNodes() {
		String src = """
				architecture-beta
				group base(server)[Base]
				service farm(server)[Farm] in base
				service store(database)[Store] in base

				farm{group}:R --> L:store{group}
				farm:T --> B:store
				""";
		Flowchart fc = assertInstanceOf(Flowchart.class, MermaidParser.parse(src));
		List<String> ids = fc.nodes().stream().map(FlowNode::id).toList();
		assertEquals(2, ids.size(), "only the two services should be nodes, got " + ids);
		assertTrue(ids.containsAll(List.of("farm", "store")), ids.toString());
		assertTrue(ids.stream().noneMatch(id -> id.contains("{") || id.contains("group")), ids.toString());
		for (FlowEdge e : fc.edges()) {
			assertTrue(ids.contains(e.from()) && ids.contains(e.to()), "edge points at an unknown node: " + e.from() + " -> " + e.to());
		}
		assertEquals(2, fc.edges().size());
	}

	@Test
	void sequenceDiagramIgnoresBoxAndParBlocks() {
		String src = """
				sequenceDiagram
				    autonumber
				    box rgba(30, 41, 59, 0.7) Server Runtime
				        participant Plugin as ServerPlugin
				        participant Rig as RigRenderer
				    end
				    participant Viewer as Observer Client
				    Plugin->>Rig: attachRig
				    par Every Tick Flush
				        Rig->>Viewer: Bundle(dirty bone transform deltas)
				    end
				    alt Owner drinks Invisibility Potion
				        Rig->>Viewer: DestroyEntities
				    else Owner toggles settings
				        Plugin->>Viewer: sendRestorePackets
				    end
				""";
		Sequence seq = assertInstanceOf(Sequence.class, MermaidParser.parse(src));
		assertEquals(3, seq.participants().size());
		assertEquals("ServerPlugin", seq.participants().get(0).label());
		assertEquals(4, seq.items().size());
	}

	@Test
	void skipsFrontmatterBeforeDiagramHeader() {
		String src = """
				---
				title: Example
				---
				flowchart LR
				  A --> B
				""";
		assertInstanceOf(Flowchart.class, MermaidParser.parse(src));
	}

	@Test
	void parsesAndLaysOutSequenceDiagram() {
		String src = """
				sequenceDiagram
				  autonumber
				  actor Player
				  participant Server as Purpur 26.3
				  Player->>Server: Join World
				  Note right of Server: Load chunks
				  Server-->>Player: World Data
				  Server->>Server: Tick
				""";
		Parsed parsed = MermaidParser.parse(src);
		Sequence seq = assertInstanceOf(Sequence.class, parsed);
		assertTrue(seq.autonumber());
		assertEquals(2, seq.participants().size());
		assertEquals(4, seq.items().size());

		LayoutResult layout = MermaidLayout.layout(seq, FIXED_MEASURER, 300);
		assertNotNull(layout);
		assertNoNodeOverlaps(layout.debugNodeBoxes());
		assertTrue(layout.texts().stream().anyMatch(t -> t.text().startsWith("1. Join World")));
	}

	@Test
	void parsesAndLaysOutPieChart() {
		String src = """
				pie showData
				  title Base Resources
				  "Iron" : 50
				  "Gold" : 30
				  "Diamond" : 20
				""";
		Parsed parsed = MermaidParser.parse(src);
		Pie pie = assertInstanceOf(Pie.class, parsed);
		assertEquals("Base Resources", pie.title());
		assertTrue(pie.showData());
		assertEquals(3, pie.slices().size());

		LayoutResult layout = MermaidLayout.layout(pie, FIXED_MEASURER, 240);
		assertNotNull(layout);
		assertTrue(layout.texts().stream().anyMatch(t -> t.text().contains("50.0%")));
	}

	@Test
	void parsesMermaidV11EdgeIdsClassDefsParallelogramsAndNestedSubgraphs() {
		String src = """
				flowchart LR
				    src((" ")) fastEdge1@==>|"fast…"| hot["Busy / live right now"]
				    src flow1@-->|"flow…"| normal["Regular flow"]
				    src idleEdge1@-.->|"idle…"| background["Background / scheduled"]
				    src e1@-.->|"any other name"| dead["Not happening, blocked<br>or a dead end"]
				    subgraph outer["Outer Group"]
				        subgraph inner["Inner Group"]
				            p[/Parallelogram/] e2@--- q["Notes/&lt;Topic&gt;/"]
				        end
				    end
				    classDef hotC fill:#b71c1c,stroke:#ef5350,color:#fff
				    class hot,normal hotC
				""";
		Parsed parsed = MermaidParser.parse(src);
		Flowchart fc = assertInstanceOf(Flowchart.class, parsed);
		assertEquals(7, fc.nodes().size());
		assertEquals(5, fc.edges().size());
		assertEquals(2, fc.subgraphs().size());
		FlowNode hot = fc.nodes().stream().filter(n -> n.id().equals("hot")).findFirst().orElseThrow();
		assertNotNull(hot.style());
		assertNotNull(hot.style().fillArgb());
		FlowNode q = fc.nodes().stream().filter(n -> n.id().equals("q")).findFirst().orElseThrow();
		assertEquals("Notes/<Topic>/", q.label());

		LayoutResult layout = MermaidLayout.layout(fc, FIXED_MEASURER, 400);
		assertNotNull(layout);
		assertNoNodeOverlaps(layout.debugNodeBoxes());
	}

	@Test
	void fallsBackOnUnsupportedOrOverLimitDiagrams() {
		assertNull(MermaidParser.parse("gantt\n  title Schedule\n  section A\n  Task :a1, 2026-01-01, 5d"));

		StringBuilder big = new StringBuilder("flowchart TD\n");
		for (int i = 0; i < MermaidDiagram.MAX_NODES + 5; i++) {
			big.append("N").append(i).append("[Node ").append(i).append("]\n");
		}
		assertNull(MermaidParser.parse(big.toString()));
	}

	private static void assertNoNodeOverlaps(List<NodeBox> boxes) {
		for (int i = 0; i < boxes.size(); i++) {
			NodeBox a = boxes.get(i);
			for (int j = i + 1; j < boxes.size(); j++) {
				NodeBox b = boxes.get(j);
				boolean overlap = a.x() < b.x() + b.w()
						&& a.x() + a.w() > b.x()
						&& a.y() < b.y() + b.h()
						&& a.y() + a.h() > b.y();
				assertFalse(overlap, "Nodes overlap: " + a + " and " + b);
			}
		}
	}

}
