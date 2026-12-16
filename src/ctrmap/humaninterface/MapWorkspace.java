package ctrmap.humaninterface;

import ctrmap.LoadedZone;
import ctrmap.formats.codepatch.ZoneLimitPatch;
import java.awt.*;
import java.util.ArrayList;
import javax.swing.*;

/** Shortcuts scoped to the open map. The map browser remains the single owner of map selection. */
public final class MapWorkspace extends JPanel {
	private final JLabel badge = new JLabel();
	private final JButton events;
	private final java.util.List<JButton> buttons = new ArrayList<>();
	private final LoadedZone current;

	public MapWorkspace(LoadedZone current, Runnable create, Runnable editEvents, Runnable scripts,
			Runnable elevation, Runnable encounters, Runnable properties) {
		super(new FlowLayout(FlowLayout.LEFT, 6, 5));
		this.current = current;
		setBackground(EditorDesk.PAPER);
		setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, EditorDesk.RULE));
		JButton add = action("New Map…", "Create a blank map or copy this map into a new zone", create);
		add.setBackground(EditorDesk.TEAL);
		add.setForeground(Color.WHITE);
		add.setFont(add.getFont().deriveFont(Font.BOLD));
		add.setName("newMap");
		badge.setBorder(BorderFactory.createEmptyBorder(0, 9, 0, 6));
		badge.setForeground(EditorDesk.INK);
		badge.setFont(badge.getFont().deriveFont(Font.BOLD));
		add(badge);
		events = action("Events", "Place people, objects, warps and triggers", editEvents);
		action("Event scripts", "Write local commands and dialogue", scripts);
		action("Elevation", "Edit ground heights on the current map", elevation);
		action("Encounters", "Edit wild encounters for this map", encounters);
		action("Properties", "Open this map's settings in Zone Loader", properties);
		refresh();
	}

	private JButton action(String label, String tooltip, Runnable handler) {
		JButton b = new JButton(label);
		b.setToolTipText(tooltip);
		b.addActionListener(e -> handler.run());
		b.setMargin(new Insets(4,10,4,10));
		buttons.add(b);
		add(b);
		return b;
	}

	public void refresh() {
		boolean open = current.isOpen() && current.index() >= 0 && current.open().entities != null;
		for (JButton b : buttons) b.setEnabled(open);
		int id = current.index();
		badge.setText(!open ? "Select a map" : (id < ZoneLimitPatch.BASE_ZONES ? "Map " : "Added map ") + id);
		events.setText(open ? "Events (" + MapEventOps.entries(current.open().entities).size() + ")" : "Events");
	}
}
