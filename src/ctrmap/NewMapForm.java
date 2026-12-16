package ctrmap;

import ctrmap.NewMapWizard.Options;
import ctrmap.NewMapWizard.Result;
import ctrmap.formats.codepatch.ZoneLimitPatch;
import ctrmap.formats.containers.ContainerBytes;
import ctrmap.formats.containers.GR;
import ctrmap.formats.tilemap.PaintedHeights;
import ctrmap.formats.mapmatrix.MapMatrix;
import ctrmap.formats.text.LocationNames;
import ctrmap.formats.zone.ZoneEntities;
import ctrmap.formats.zone.ZoneEntities.Warp;
import ctrmap.gamedef.ArchiveType;
import ctrmap.humaninterface.LoadingDialog;
import ctrmap.humaninterface.SaveHistory;
import ctrmap.setup.OrasImport;
import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.ExecutionException;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import static ctrmap.util.LittleEndian.u16;

/** A compact two-step dialog. Keep choices intact when validation or review takes the user back. */
final class NewMapForm extends JPanel {
	private final int source, next, count;
	private final ZoneEntities events;
	private final String template;
	private final JTextField name = new JTextField(24);
	private final JComboBox<String> layout = new JComboBox<>(new String[]{"Blank canvas", "Copy the template layout"});
	private final JSpinner width = number(1, 1, 8), height = number(1, 1, 8);
	private final JLabel size = new JLabel();
	private final JCheckBox copy = new JCheckBox("Copy events and local scripts");
	private final JCheckBox link = new JCheckBox("Connect both maps with a pair of warps");
	private final Endpoint from = new Endpoint(), to = new Endpoint();
	private final JLabel note = new JLabel();
	private final int defaultX, defaultY, defaultZ;
	private final MapMatrix.Grid grid;

	NewMapForm(WorkspaceSession ws, int source) throws IOException {
		super(new GridBagLayout());
		this.source = source;
		MasterTable master = MasterTable.read(ws);
		next = master.zones();
		count = ZoneLimitPatch.masterIndexFrom(next, 1);
		if (source < 0 || source >= next) throw new IOException("Choose a template in the map browser first.");
		int place = u16(master.row(source), ZoneManager.PARENTMAP_OFFSET) & ZoneManager.PARENTMAP_MASK;
		template = LocationNames.zoneLabel(ws, place, source);
		byte[] zone = ZoneTables.zoneNow(ws, source);
		events = new ZoneEntities(ContainerBytes.subfile(zone, 1));
		File file = ws.getWorkspaceFile(ArchiveType.MAP_MATRIX, master.id(ZoneResource.MAP, source));
		if (file == null) throw new IOException("The template's map matrix is missing. Pack any pending layout changes first.");
		byte[] matrix = Files.readAllBytes(file.toPath());
		grid = MapMatrix.Grid.of(matrix);
		int[][] regions = MapMatrix.regionsOwnedBy(matrix, source);
		if (regions.length == 0) throw new IOException("Choose a template with at least one map region.");
		int[] proposal = suggestDoor(ws, matrix, regions);
		defaultX = proposal[0];
		defaultY = proposal[1];
		defaultZ = proposal[2];

		setBorder(new EmptyBorder(4, 6, 4, 6));
		JLabel title = new JLabel("Map " + next + "   ·   " + template);
		title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() + 3));
		line(null, title);
		name.setText("New Map " + next);
		name.selectAll();
		line("Location name", name);
		line("Starting point", layout);
		line("Regions", row(width, new JLabel("×"), height, size));
		line("Events", copy);
		copy.setPreferredSize(new Dimension(365, copy.getPreferredSize().height));
		line(null, new JSeparator());
		line(null, link);
		line("Entrance", from.warp);
		line("Template tile", from.tile);
		line("Return", to.warp);
		line("New map tile", to.tile);
		line(null, note);
		line(null, new JLabel("New doors block one tile. Walk north from the tile just below the door."));
		from.x.setValue(defaultX);
		from.y.setValue(defaultY);
		from.z.setValue(defaultZ);
		for (int i = 0; i < events.warps.size(); ++i) {
			Warp w = events.warps.get(i);
			String label = "Reuse #" + i + " at (" + w.x/18 + ", " + w.y/18 + ")  →  " + w.targetZone + " / #" + w.targetWarpId;
			from.warp.addItem(label);
			to.warp.addItem(label);
		}
		layout.addActionListener(e -> {
			to.x.setValue(blank() ? 20 : defaultX);
			to.y.setValue(blank() ? 20 : defaultY);
			to.z.setValue(blank() ? 0 : defaultZ);
			copy.setSelected(!blank());
			refresh();
		});
		width.addChangeListener(e -> refresh());
		height.addChangeListener(e -> refresh());
		link.addActionListener(e -> refresh());
		copy.addActionListener(e -> refresh());
		from.warp.addActionListener(e -> refresh());
		to.warp.addActionListener(e -> refresh());
		refresh();
	}

	/** Start at a clear pair of level tiles. The displayed values remain editable. */
	private int[] suggestDoor(WorkspaceSession ws, byte[] matrix, int[][] cells) {
		for (int[] cell : cells) {
			File file = ws.getWorkspaceFile(ArchiveType.FIELD_DATA, cell[0]);
			if (file == null) continue;
			GR region = new GR(file, ws);
			byte[] tiles = region.getFile(0);
			boolean[][] open = PaintedHeights.walkableTiles(tiles);
			if (open == null) continue;
			float[][] surface = PaintedHeights.sampleBaseY(region.getFile(2));
			int score = Integer.MAX_VALUE;
			int[] best = null;
			for (int y = 1; y < 38; ++y) for (int x = 1; x < 39; ++x) {
				if (!open[y][x] || !open[y+1][x] || !Float.isFinite(surface[y][x])
						|| !Float.isFinite(surface[y+1][x]) || Math.abs(surface[y][x]-surface[y+1][x]) > 1) continue;
				int gx = cell[1]*40 + x, gy = cell[2]*40 + y;
				if (grid.hasZoneLayer && (u16(matrix, grid.zoneLayerOffset()+2*(gy/10*4*grid.width+gx/10)) != source
						|| u16(matrix, grid.zoneLayerOffset()+2*((gy+1)/10*4*grid.width+gx/10)) != source)) continue;
				if (!NewMapWizard.spaceForDoor(events, gx, gy)) continue;
				int distance = Math.abs(x-20) + Math.abs(y-20);
				// Prefer a plain walking surface over water, ledges or a special movement tile.
				if (tiles[7+(y*40+x)*4] != 0 || tiles[7+((y+1)*40+x)*4] != 0) distance += 40;
				int z = Math.round(surface[y][x]);
				if (distance < score && z >= Short.MIN_VALUE && z <= Short.MAX_VALUE) {
					best = new int[]{gx, gy, z};
					score = distance;
				}
			}
			if (best != null) return best;
		}
		return new int[]{cells[0][1]*40+20, cells[0][2]*40+20, 0};
	}

	private static JSpinner number(int value, int min, int max) {
		return new JSpinner(new SpinnerNumberModel(value, min, max, 1));
	}

	private static JPanel row(Component... fields) {
		JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
		for (Component field : fields) panel.add(field);
		return panel;
	}

	private int line;
	private void line(String label, JComponent c) {
		GridBagConstraints g = new GridBagConstraints();
		g.gridy = line++;
		g.insets = new Insets(4, 0, 4, 0);
		g.anchor = GridBagConstraints.LINE_START;
		if (label != null) {
			g.insets.right = 16;
			JLabel key = new JLabel(label);
			key.setLabelFor(c);
			add(key, g);
			g.insets.right = 0;
			g.gridx = 1;
		} else g.gridwidth = 2;
		g.weightx = 1;
		g.fill = GridBagConstraints.HORIZONTAL;
		add(c, g);
	}

	private static int value(JSpinner n) { return (Integer)n.getValue(); }

	private static final class Endpoint {
		final JComboBox<String> warp = new JComboBox<>(new String[]{"Add a warp at a free tile"});
		final JSpinner x = number(20, 0, 1819), y = number(20, 0, 1819), z = number(0, -32768, 32767);
		final JPanel tile = row(new JLabel("X"), x, new JLabel("Y"), y, new JLabel("Height"), z);
		void state(boolean enabled, boolean allowExisting, boolean flat) {
			if (!allowExisting && warp.getSelectedIndex() != 0) warp.setSelectedIndex(0);
			warp.setEnabled(enabled && allowExisting && warp.getItemCount() > 1);
			boolean fresh = enabled && warp.getSelectedIndex() == 0;
			for (Component c : tile.getComponents()) c.setEnabled(fresh && (c != z || !flat));
		}
		String describe() {
			return warp.getSelectedIndex() > 0 ? warp.getSelectedItem().toString()
				: "Add at (" + value(x) + ", " + value(y) + "), height " + value(z) + " · blocks this tile";
		}
	}

	private boolean blank() { return layout.getSelectedIndex() == 0; }
	private boolean copied() { return !blank() && copy.isSelected(); }

	private void refresh() {
		width.setEnabled(blank());
		height.setEnabled(blank());
		copy.setEnabled(!blank());
		copy.setText(blank() ? "Copy events (requires the template layout)"
			: "Copy events and local scripts (" + events.npcs.size() + " NPCs, " + events.warps.size() + " warps)");
		int w = blank() ? value(width) : grid.width, h = blank() ? value(height) : grid.height;
		size.setText("   " + 40*w + " × " + 40*h + " tiles");
		link.setText("Connect map " + source + " and map " + next + " with a pair of warps");
		from.state(link.isSelected(), true, false);
		to.state(link.isSelected(), copied(), blank());
		note.setText(!link.isSelected() ? "You can add an entrance later in Events."
			: (from.warp.getSelectedIndex() > 0 || to.warp.getSelectedIndex() > 0)
				? "Reusing a warp replaces its current destination."
				: "Use global tile coordinates and height in game units.");
	}

	private Options options() throws Exception {
		for (JSpinner n : new JSpinner[]{width, height, from.x, from.y, from.z, to.x, to.y, to.z})
			if (n.isEnabled()) n.commitEdit();
		Options o = new Options(source, name.getText());
		if (o.name.isEmpty() || o.name.length() > 36) throw new IOException("Enter a location name of 1–36 characters.");
		o.blank = blank();
		o.copyEvents = copied();
		o.width = value(width);
		o.height = value(height);
		o.link = link.isSelected();
		o.sourceWarp = from.warp.getSelectedIndex()-1;
		o.targetWarp = to.warp.getSelectedIndex()-1;
		o.sourceX = value(from.x);
		o.sourceY = value(from.y);
		o.sourceZ = value(from.z);
		o.targetX = value(to.x);
		o.targetY = value(to.y);
		o.targetZ = value(to.z);
		return o;
	}

	private String review(Options o) {
		int spares = count - next - 1;
		return "Create “" + o.name + "” as map " + next + " from " + template + "\n"
			+ (o.blank ? "Flat ground" : "Template layout") + "   ·   " + size.getText().trim()
			+ "   ·   Empty wild encounters\n"
			+ (o.copyEvents ? "Copy " + events.npcs.size() + " NPCs, " + events.furniture.size() + " objects, "
				+ (events.triggers1.size()+events.triggers2.size()) + " triggers and " + events.warps.size() + " warps.\n"
				+ "Story flags and scripted destinations still refer to the same game progress.\n"
				: "Start with an empty event list and a new local script.\n")
			+ (o.link ? "\nMap " + source + "    " + from.describe() + "\nMap " + next + "    " + to.describe() + "\n"
				+ (o.sourceWarp >= 0 || o.targetWarp >= 0 ? "Reused warps lose their old destinations. Other maps’ return links stay in place.\n" : "")
				: "\nNo entrance yet. Add one in Events before testing.\n")
			+ "\n" + ZoneAppender.sharedWarning(source) + "\n"
			+ "This uses " + (spares+1) + " area IDs. Find " + spares + " extra blank maps under Added maps.\n\n"
			+ "Pack all pending edits and update code.ips in the workspace.\n"
			+ "Install the patch with the maps before starting the game. Packing prevents Undo.";
	}

	static int open(JFrame owner, WorkspaceSession ws, int source, SaveHistory history, Runnable reread) {
		try {
			NewMapWizard.requireGame(ws);
			NewMapForm form = new NewMapForm(ws, source);
			String[] edit = {"Review…", "Cancel"}, confirm = {"Create and pack", "Back", "Cancel"};
			while (Ui.formOption(owner, form, "New map", JOptionPane.DEFAULT_OPTION,
				JOptionPane.PLAIN_MESSAGE, edit, edit[0]) == 0) {
				Options o;
				try { o = form.options(); }
				catch (Exception ex) {
					Ui.error(owner, Ui.reason(ex), "Check map details");
					continue;
				}
				int answer = Ui.option(owner, form.review(o), "Review map " + form.next, JOptionPane.DEFAULT_OPTION,
					JOptionPane.PLAIN_MESSAGE, confirm, confirm[0]);
				if (answer == 1) continue;
				if (answer != 0) break;
				byte[] code = OrasImport.pickCode(owner, ws);
				if (code == null) break;
				Build worker = new Build(ws, o, code, reread);
				try {
					Result result = worker.build();
					if (!worker.warnings.isEmpty()) {
						JTextArea details = new JTextArea(String.join("\n\n", worker.warnings), 12, 62);
						details.setEditable(false);
						details.setLineWrap(true);
						details.setWrapStyleWord(true);
						details.setCaretPosition(0);
						Ui.show(owner, new JScrollPane(details), details.getText(),
							"Map packed. Check these issues before deploying", JOptionPane.WARNING_MESSAGE);
						return result.zone;
					}
					Ui.message(owner, "Map " + result.zone + " was packed and verified.\n"
						+ (o.link ? "Entrance " + source + " / #" + result.sourceWarp + "   ↔   " + result.zone + " / #" + result.targetWarp + "\n" : "")
						+ "\nDeploy with the matching patch before starting the game.\n" + NewMapWizard.patchFile(ws),
						"Map created", JOptionPane.INFORMATION_MESSAGE);
					return result.zone;
				} catch (ExecutionException failure) {
					String reason = Ui.reason(failure.getCause());
					if (worker.kept == null) {
						Ui.error(owner, reason, "Map creation stopped");
						continue;
					}
					Ui.error(owner, reason + "\n\nThe map was staged but packing or verification failed. "
						+ "Check the working archives and pack again before deploying.", "Check workspace");
					break;
				} finally {
					if (worker.kept != null && history != null) history.keep(worker.kept);
				}
			}
		} catch (Exception ex) {
			Ui.error(owner, Ui.reason(ex), "New map");
		}
		return -1;
	}

	private static final class Build extends SwingWorker<Result, Void> {
		final WorkspaceSession ws;
		final Options options;
		final byte[] code;
		final Runnable reread;
		final LoadingDialog progress = LoadingDialog.makeDialog("Creating the map and checking game archives…");
		WorkspaceUnit.Kept kept;
		List<String> warnings;
		Build(WorkspaceSession ws, Options o, byte[] code, Runnable reread) {
			this.ws = ws;
			options = o;
			this.code = code;
			this.reread = reread;
		}
		Result build() throws InterruptedException, ExecutionException {
			execute();
			if (!GraphicsEnvironment.isHeadless()) progress.showDialog();
			return get();
		}
		@Override protected void done() { progress.close(); }
		@Override protected Result doInBackground() throws Exception {
			Result result;
			try (WorkspaceUnit unit = WorkspaceUnit.begin("Create " + options.name, ws)) {
				result = NewMapWizard.create(ws, options, code);
				if (reread != null) WorkspaceUnit.inMemory(reread, reread);
				kept = unit.commitKeeping();
			}
			warnings = ws.packArchives((percent, message) -> {
				progress.setBarPercent(percent);
				progress.setDescription(message);
			});
			progress.setDescription("Checking the new map…");
			NewMapWizard.verifyPacked(ws, options, result);
			return result;
		}
	}
}
