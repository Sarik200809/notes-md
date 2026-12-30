package dev.sarik.notesmd.gametest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Stream;

import com.mojang.blaze3d.platform.InputConstants;

import dev.sarik.notesmd.NotesMd;
import dev.sarik.notesmd.config.NotesConfig;
import dev.sarik.notesmd.gui.SettingsList;
import dev.sarik.notesmd.note.Note;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;

/**
 * Drives the mod's screens with real mouse and keyboard input. Every test case gets a fresh vault
 * folder and default settings. A failing case is recorded and the rest still run, so one CI run
 * lists everything that is broken.
 */
final class GameTestHelper {

	interface Case {
		void run() throws Exception;
	}

	private record Bounds(double x, double y) {
	}

	private final ClientGameTestContext context;
	private final Path vaultsRoot;
	private final List<String> failures = new ArrayList<>();
	private int passed;
	Path vault;

	GameTestHelper(ClientGameTestContext context) {
		this.context = context;
		this.vaultsRoot = context.computeOnClient(mc -> mc.gameDirectory.toPath().toAbsolutePath().normalize()).resolve("test-vaults");
	}

	void run(String name, Case testCase) {
		try {
			vault = Files.createDirectories(vaultsRoot.resolve(name));
			context.runOnClient(mc -> {
				mc.gui.setScreen(null);
				NotesMd.pinnedNote = null;
				NotesConfig.resetDefaults();
				NotesConfig.vaultPath = vault.toString();
				NotesConfig.bumpRevision();
				NotesMd.applyConfigChange();
				Note.rebuildIndexOnly();
			});
			context.waitTicks(2);
			testCase.run();
			passed++;
			NotesMd.LOGGER.info("[gametest] PASS {}", name);
		} catch (Throwable t) {
			failures.add(name + ": " + t.getMessage());
			NotesMd.LOGGER.error("[gametest] FAIL {}", name, t);
			context.takeScreenshot("FAILED-" + name);
		}
	}

	void finish() {
		context.runOnClient(mc -> mc.gui.setScreen(null));
		NotesMd.LOGGER.info("[gametest] {} passed, {} failed", passed, failures.size());
		if (!failures.isEmpty()) {
			throw new AssertionError(failures.size() + " in-game test(s) failed:\n - " + String.join("\n - ", failures));
		}
	}

	// Files

	Path write(String relative, String text) throws IOException {
		return writeBytes(relative, text.getBytes(StandardCharsets.UTF_8));
	}

	Path writeBytes(String relative, byte[] bytes) throws IOException {
		Path file = vault.resolve(relative);
		Files.createDirectories(file.getParent());
		return Files.write(file, bytes);
	}

	String read(String relative) throws IOException {
		return Files.readString(vault.resolve(relative), StandardCharsets.UTF_8);
	}

	/** Every file in the test vault, as sorted relative paths. */
	List<String> vaultFiles() throws IOException {
		try (Stream<Path> files = Files.walk(vault)) {
			return files.filter(Files::isRegularFile).map(p -> vault.relativize(p).toString().replace('\\', '/')).sorted().toList();
		}
	}

	// Screens

	<S extends Screen> void open(java.util.function.Supplier<S> screen) {
		context.setScreen(screen::get);
		context.waitTicks(2);
	}

	Screen screen() {
		return context.computeOnClient(mc -> mc.gui.screen());
	}

	void waitUntil(String what, Predicate<Minecraft> condition) {
		try {
			context.waitFor(condition, 100);
		} catch (AssertionError e) {
			throw new AssertionError("timed out waiting for: " + what);
		}
	}

	void waitForButton(String label) {
		waitUntil("a \"" + label + "\" button", mc -> findButton(mc, label) != null);
	}

	/**
	 * The visible button whose label starts with {@code label}.
	 */
	private static AbstractWidget findButton(Minecraft mc, String label) {
		Screen screen = mc.gui.screen();
		if (screen == null) {
			return null;
		}
		for (GuiEventListener child : screen.children()) {
			if (child instanceof AbstractButton b && b.visible && b.getMessage().getString().startsWith(label)) {
				return b;
			}
		}
		return null;
	}

	String buttonLabel(String label) {
		return context.computeOnClient(mc -> {
			AbstractWidget button = findButton(mc, label);
			return button != null ? button.getMessage().getString() : null;
		});
	}

	/** Clicks the visible button whose label starts with {@code label}. */
	void click(String label) {
		clickWidget("button \"" + label + "\"", mc -> findButton(mc, label));
	}

	private static SettingsList.Row settingRow(Minecraft mc, String label) {
		for (GuiEventListener child : mc.gui.screen().children()) {
			if (child instanceof SettingsList list) {
				for (SettingsList.Row row : list.children()) {
					if (row.label().equals(label)) {
						return row;
					}
				}
			}
		}
		throw new AssertionError("no setting \"" + label + "\" on " + mc.gui.screen());
	}

	/** Explanation shown below the name of a setting. */
	String settingText(String label) {
		return context.computeOnClient(mc -> settingRow(mc, label).description());
	}

	private void scrollToSetting(String label) {
		context.runOnClient(mc -> {
			for (GuiEventListener child : mc.gui.screen().children()) {
				if (child instanceof SettingsList list) {
					list.scrollTo(settingRow(mc, label));
				}
			}
		});
		context.waitTicks(2);
	}

	/** Clicks the middle of a setting's control. */
	void clickSetting(String label) {
		scrollToSetting(label);
		clickWidget("setting \"" + label + "\"", mc -> settingRow(mc, label).control());
	}

	/** Replaces the text of a setting with real key presses. */
	void typeSetting(String label, String text) {
		clickSetting(label);
		context.runOnClient(mc -> ((EditBox) settingRow(mc, label).control()).setValue(""));
		type(text);
		context.waitTicks(10);
	}

	boolean hasSetting(String label) {
		return context.computeOnClient(mc -> {
			try {
				return settingRow(mc, label) != null;
			} catch (AssertionError e) {
				return false;
			}
		});
	}

	/** Puts the cursor at the end of the title. */
	void clickTitleField() {
		clickWidget("title field", mc -> {
			for (GuiEventListener child : mc.gui.screen().children()) {
				if (child instanceof EditBox box) {
					return box;
				}
			}
			return null;
		});
		press(InputConstants.KEY_END);
	}

	/** No two buttons may overlap, and none may leave the window. */
	void checkButtonLayout() {
		context.runOnClient(mc -> {
			Screen screen = mc.gui.screen();
			List<AbstractButton> buttons = new ArrayList<>();
			for (GuiEventListener child : screen.children()) {
				if (child instanceof AbstractButton b && b.visible) {
					check(b.getY() >= 0 && b.getY() + b.getHeight() <= screen.height, b.getMessage().getString() + " is outside the window");
					for (AbstractButton other : buttons) {
						check(!b.getRectangle().overlaps(other.getRectangle()),
								b.getMessage().getString() + " overlaps " + other.getMessage().getString());
					}
					buttons.add(b);
				}
			}
			check(!buttons.isEmpty(), "no buttons on " + screen);
		});
	}

	private void clickWidget(String what, java.util.function.Function<Minecraft, AbstractWidget> finder) {
		Bounds at = context.computeOnClient(mc -> {
			AbstractWidget widget = finder.apply(mc);
			if (widget == null) {
				return null;
			}
			check(widget.active, what + " is disabled");
			double scale = mc.getWindow().getGuiScale();
			return new Bounds((widget.getX() + widget.getWidth() / 2.0) * scale, (widget.getY() + widget.getHeight() / 2.0) * scale);
		});
		check(at != null, "no " + what + " on " + screen());
		context.getInput().setCursorPos(at.x(), at.y());
		context.waitTick();
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTicks(2);
	}

	void type(String text) {
		context.getInput().typeChars(text);
		context.waitTick();
	}

	void press(int key) {
		context.getInput().pressKey(key);
		context.waitTicks(2);
	}

	void screenshot(String name) {
		context.waitTicks(3);
		context.takeScreenshot(name);
	}

	// Assertions

	static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}

	static void checkEquals(Object expected, Object actual, String what) {
		check(java.util.Objects.equals(expected, actual), what + ": expected <" + expected + "> but was <" + actual + ">");
	}

}
