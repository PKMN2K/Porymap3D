package ctrmap.tests;

import ctrmap.LoadedZone;
import ctrmap.Ui;
import ctrmap.humaninterface.CollEditPanel;
import ctrmap.humaninterface.PanelScene3D;
import ctrmap.humaninterface.PracticeMaps;
import ctrmap.humaninterface.TileMapPanel;
import ctrmap.humaninterface.UndoHistory;
import ctrmap.humaninterface.ZoneDocuments;
import ctrmap.humaninterface.tools.ToolSelection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import javax.swing.JOptionPane;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;

/** Swing regression test using a private home folder and synthetic regions. Requires a display. */
public final class PracticeMapsTest {
	public static void main(String[] args) throws Exception {
		Path temp = Scratch.dir("p3m-test").toPath();
		System.setProperty("user.home", temp.toString());
		SwingUtilities.invokeAndWait(() -> {
			try {
				exercise(temp.resolve("Porymap3D/Practice"));
			} catch (Exception ex) {
				throw new AssertionError(ex);
			}
		});
		System.out.println("Practice maps passed");
	}

	private static void check(boolean ok, String check) {
		if (!ok) {
			throw new AssertionError(check);
		}
	}

	private static void exercise(Path dir) throws Exception {
		LoadedZone zone = new LoadedZone();
		ToolSelection tools = new ToolSelection();
		TileMapPanel[] view = new TileMapPanel[1];
		UndoHistory undo = new UndoHistory(ZoneDocuments.scope(zone, () -> view[0]), Collections::emptyList);
		TileMapPanel map = new TileMapPanel(zone, tools, new PanelScene3D(() -> null, new ArrayList<>()),
			new JScrollPane(), new CollEditPanel(tools, undo), null);
		view[0] = map;
		map.useHistory(undo, () -> map.scaleImage(1.0));
		List<String> messages = Ui.record();
		byte[] custom = {8, 10, 11, 12};
		for (int i = 0; i < 3; i++) {
			check(PracticeMaps.open(map, i, true), "open " + i + messages);
			check(!undo.settle() && !undo.canUndo() && !PracticeMaps.dirty(map), "clean baseline");
			map.tilemaps[0][0].setTileData(23, 17, custom);
			check(undo.settle() && PracticeMaps.dirty(map), "one painted gesture");
			check(undo.undo() && !PracticeMaps.dirty(map), "undo to clean");
			check(undo.redo() && PracticeMaps.dirty(map), "redo to dirty");
			check(PracticeMaps.save(map, i) && !PracticeMaps.dirty(map), "save " + i + messages);
			check(undo.undo() && PracticeMaps.dirty(map), "undo after save");
			check(undo.redo() && !PracticeMaps.dirty(map), "redo to saved");
		}
		check(messages.isEmpty(), "no unexpected dialogs " + messages);
		check(PracticeMaps.open(map, 1, true), "saved inlet opens");
		check(Arrays.equals(map.tilemaps[0][0].getTileData(23, 17), custom), "tile restored");
		check(!undo.settle() && !undo.canUndo(), "no cross-map history");
		check(PracticeMaps.open(map, 1, false) && PracticeMaps.dirty(map), "reset remains unsaved");
		Ui.record(JOptionPane.CANCEL_OPTION, JOptionPane.NO_OPTION);
		check(!PracticeMaps.open(map, 0, true) && PracticeMaps.dirty(map), "cancel retains changes");
		check(PracticeMaps.askToSave(map, 1) && !PracticeMaps.dirty(map), "discard clears changes");
		check(Arrays.equals(map.tilemaps[0][0].getTileData(23, 17), custom), "discard restored saved bytes");
		Path file = dir.resolve("Brookbend.p3m");
		byte[] damaged = Files.readAllBytes(file);
		damaged[19] ^= 1;
		Files.write(file, damaged);
		messages = Ui.record();
		check(!PracticeMaps.open(map, 0, true) && messages.size() == 1, "detect corruption");
		check(!PracticeMaps.save(map, 0), "reject incorrect target");
		check(PracticeMaps.save(map, 1), "current document intact");
		check(Arrays.equals(damaged, Files.readAllBytes(file)), "corrupt source untouched");
		Ui.stopRecording();
	}
}
