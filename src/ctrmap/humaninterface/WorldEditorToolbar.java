package ctrmap.humaninterface;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.ActionListener;
import java.awt.geom.Path2D;
import javax.swing.AbstractButton;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.plaf.basic.BasicButtonUI;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JRadioButton;
import javax.swing.JToggleButton;
import javax.swing.JToolBar;

/**
 * World Editor tools and view controls, with a smaller set for practice maps.
 * The pressed button identifies the active tool, while currentToolText()
 * retains the original editor's status text for callers.
 *
 * <p>It OWNS these widgets. They were sixteen public statics of the main
 * window, four of them reached into from other files - the Set button by
 * TileEditForm, the label by the input manager, Undo/Redo by TileUndo - and
 * the rest reachable by anything that static-imported the window. What
 * anyone outside needs is offered by name instead: {@link #selectSetTool},
 * {@link #selectPaintTool}, {@link #setView3D}; the undo buttons follow
 * TileUndo on their own.
 *
 * <p>The row knows nothing about the window. Who makes the tool when a
 * button is pressed, and what the view toggle does, are handed in - which is
 * what lets MainframeShapeTest build it with no display and read it back.
 */
public class WorldEditorToolbar extends JToolBar {

	// Command, existing tool name, symbol, tooltip, Porymap3D label.
	private static final String[][] TOOLS = {
		{"edit", "Edit", "_tool_edit", "Inspect a tile and view its settings.", "Inspect"},
		{"set", "Set", "_tool_set", "Paint movement and encounter settings onto tiles.", "Brush"},
		{"fill", "Fill", "_tool_fill", "Drag a rectangle to fill it with the selected tile settings.", "Rectangle"},
		{"cam", "Camera", "_tool_cam", "Place and adjust camera zones.", "Camera"},
		{"prop", "Prop", "_tool_prop", "Place and edit objects such as trees and signs.", "Props"},
		{"npc", "NPC", "_tool_npc", "Place and edit people on the map.", "NPCs"},
		{"warp", "Warp", "_tool_warp", "Connect doors, stairs and other transitions.", "Warps"},
		{"trigger", "Trigger", "_tool_trigger", "Place script triggers for interactions and step events.", "Triggers"},
		{"paint", "Map Builder", "_tool_paint", "Open Map Builder for terrain, elevation, buildings and decor.", "Terrain"},
		{"geo", "Geometry", "_tool_geo", "Select, move or copy a section of the 3D map.", "Geometry"},
	};
	private static final Color INK = new Color(0x233D56);
	private static final Color TEAL = new Color(0x087D79);
	private static final Color LINE = new Color(0xD5DFE9);
	private static final Color MUTED = new Color(0x53687E);
	private static final Color SELECTED = new Color(0xE1F4F0);
	private static final Color HOVER = new Color(0xEFF4F8);
	private static final String LABEL = "Porymap3D.toolLabel";
	private static final String SAMPLE = "Right-click to sample a tile";
	private static final String INSPECT = "Click a tile to inspect it";
	private final AbstractButton[] row;
	private final Separator historyDivider = new Separator();
	private final Separator viewDivider = new Separator();
	private boolean practice;
	private boolean stacked;
	private boolean iconsOnly;
	private int hintX;

	private final JRadioButton[] tools = new JRadioButton[TOOLS.length];
	private final JLabel currentTool = new JLabel("Current tool: Edit");
	private final JButton undo = new JButton("↶ Undo");
	private final JButton redo = new JButton("↷ Redo");
	private final JToggleButton view3D = new JToggleButton("3D view");
	private final JToggleButton fogOff = new JToggleButton("Fog off");

	/**
	 * @param toolSwitch gets each tool button's action command ("edit", "set",
	 * "fill", "cam", "prop", "npc", "warp", "trigger", "paint", "geo") when the
	 * user picks it: the input manager, which makes the tool
	 * @param viewToggle what pressing "3D view" does. The window decides from
	 * what it is actually showing and calls {@link #setView3D} back, so the
	 * toggle can never disagree with the view
	 */
	public WorldEditorToolbar(ActionListener toolSwitch, Runnable viewToggle, Runnable fogToggle,
			UndoHistory history) {
		if (history == null) {
			throw new IllegalArgumentException("the tool row must be handed the zone's history its undo buttons"
				+ " take back from");
		}
		this.history = history;
		setFloatable(false);
		setLayout(null);
		setBackground(Color.WHITE);
		setOpaque(true);
		setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, LINE));
		setFont(getFont().deriveFont(Font.PLAIN, 12f));
		ButtonGroup group = new ButtonGroup();
		for (int i = 0; i < TOOLS.length; i++) {
			String[] t = TOOLS[i];
			JRadioButton b = new JRadioButton(t[4]);
			style(b, t[2], t[4]);
			b.getAccessibleContext().setAccessibleDescription(t[4] + ". " + t[3]);
			b.setActionCommand(t[0]);
			b.setToolTipText(t[3]);
			b.getAccessibleContext().setAccessibleName(t[1]);
			b.addActionListener(e -> {
				currentTool.setText("Current tool: " + t[1]);
				repaint();
			});
			b.addActionListener(toolSwitch);
			group.add(b);
			add(b);
			tools[i] = b;
		}
		tools[0].setSelected(true);
		currentTool.setVisible(false);
		add(currentTool);

		//undo/redo for EVERY edit to the open zone - tiles, entities, the painter - ON the World
		//Editor where they belong (the panel's Ctrl+Z / Ctrl+Y keep working; this is the primary
		//home). It was the tile history alone (F209).
		add(historyDivider);
		style(undo, "undo", "Undo");
		style(redo, "redo", "Redo");
		undo.addActionListener(e -> history.act(this, true));
		redo.addActionListener(e -> history.act(this, false));
		add(undo);
		add(redo);
		history.addListener(this::refreshUndoRedo);
		refreshUndoRedo();

		// Display options live together at the far right.
		add(viewDivider);
		style(view3D, "view", "3D view");
		style(fogOff, "fog", "Fog off");
		view3D.setToolTipText("Show the map in 3D (fly with WASD + drag; the Map Builder updates it live). F2 = 2D, F3 = 3D.");
		view3D.setFocusable(false);
		view3D.addActionListener(e -> viewToggle.run());
		add(view3D);

		//NEXT TO THE VIEW SWITCH BECAUSE IT IS ONE. An area's fog is part of the
		//area - a cave really is black by 360 units, a route really does haze out
		//at 4000 - and drawing it honestly is what makes the editor show what the
		//player will see. It also makes some areas impossible to work in. This hides
		//it for looking at, and writes nothing: the same reason Fog & lighting is a
		//separate thing from this button.
		fogOff.setToolTipText("Hide this area\u0027s fog in the 3D view so you can see what you are editing."
			+ " Viewing only - it changes nothing in the zone and nothing that gets deployed.");
		fogOff.setFocusable(false);
		fogOff.addActionListener(e -> fogToggle.run());
		add(fogOff);

		// Keep the original tool command order for callers. Group tools by
		// task on screen, with terrain beside the tile brushes.
		row = new AbstractButton[] {
			tool("edit"), tool("set"), tool("fill"), tool("paint"), tool("prop"),
			tool("npc"), tool("warp"), tool("trigger"), tool("cam"), tool("geo"),
			undo, redo, view3D, fogOff
		};
	}

	public void selectEditTool() {
		tool("edit").doClick(0);
	}

	public void selectFillTool() {
		tool("fill").doClick(0);
	}

	/** Preserve the current brush and the history state when switching modes. */
	public void practiceMode(boolean practice) {
		this.practice = practice;
		for (int i = 3; i < row.length; i++) {
			AbstractButton b = row[i];
			if (b != undo && b != redo) {
				b.setVisible(!practice);
				b.setEnabled(!practice);
			}
		}
		viewDivider.setVisible(!practice);
		revalidate();
		repaint();
	}

	private void style(AbstractButton button, String symbol, String label) {
		button.putClientProperty(LABEL, label);
		button.setUI(new ToolUI(symbol, label));
		button.setFocusable(false);
		button.setRolloverEnabled(true);
		button.setBorderPainted(false);
		button.setOpaque(false);
		button.setFont(getFont());
	}

	@Override public Dimension getPreferredSize() {
		return new Dimension(practice ? 670 : 1024, 50);
	}

	@Override public Dimension getMinimumSize() {
		return new Dimension(practice ? 210 : 512, 48);
	}

	/** Width for the button content, before padding. */
	private int contentWidth(AbstractButton b) {
		int text = b.getFontMetrics(b.getFont()).stringWidth((String)b.getClientProperty(LABEL));
		return iconsOnly ? 16 : stacked ? Math.max(16, text) : text + 21;
	}

	private int totalContentWidth() {
		int width = 0;
		for (AbstractButton b : row) {
			if (b.isVisible()) {
				width += contentWidth(b);
			}
		}
		return width;
	}

	@Override public void doLayout() {
		int n = practice ? 5 : row.length;
		int available = getWidth() - 16 - (practice ? 11 : 22);
		stacked = false;
		iconsOnly = false;
		// Stack the label below its icon before dropping labels. The latter
		// is only needed on very narrow split panes.
		stacked = totalContentWidth() + 11 * n > available && getHeight() >= 43;
		iconsOnly = totalContentWidth() + 5 * n > available;
		int pad = Math.min(20, Math.max(0, (available - totalContentWidth()) / n));
		int x = 8;
		int h = Math.min(getHeight() - 5, stacked && !iconsOnly ? 42 : 34);
		int y = (getHeight() - h) / 2;
		int right = getWidth() - 8;
		hintX = -1;
		for (AbstractButton b : row) {
			if (!b.isVisible()) {
				continue;
			}
			if (b == undo) {
				int group = contentWidth(undo) + contentWidth(redo) + 2 * pad;
				if (!practice) {
					group += 11 + contentWidth(view3D) + contentWidth(fogOff) + 2 * pad;
				}
				int end = right - group;
				FontMetrics fm = getFontMetrics(getFont());
				if (practice && end - x >= 32 + Math.max(fm.stringWidth(SAMPLE), fm.stringWidth(INSPECT))) {
					hintX = x + 16;
				}
				x = end;
				historyDivider.setBounds(x - 6, (getHeight() - 22) / 2, 1, 22);
			} else if (b == view3D) {
				viewDivider.setBounds(x + 5, (getHeight() - 22) / 2, 1, 22);
				x += 11;
			}
			int width = contentWidth(b) + pad;
			b.setBounds(x, y, width - 2, h);
			x += width;
		}
	}

	@Override protected void paintComponent(Graphics g) {
		super.paintComponent(g);
		if (practice && hintX > 0) {
			g.setColor(MUTED);
			g.setFont(getFont());
			FontMetrics fm = g.getFontMetrics();
			g.drawString(tools[0].isSelected() ? INSPECT : SAMPLE, hintX, (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
		}
	}

	/** One visual style for the radio buttons, history buttons and view switches. */
	private final class ToolUI extends BasicButtonUI {
		final String symbol;
		final String label;

		ToolUI(String symbol, String label) {
			this.symbol = symbol;
			this.label = label;
		}

		@Override public void paint(Graphics original, JComponent component) {
			AbstractButton b = (AbstractButton)component;
			boolean active = b.isSelected() || b.getModel().isPressed();
			Graphics2D g = (Graphics2D)original.create();
			try {
				g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				int w = b.getWidth(), h = b.getHeight();
				if (active || b.getModel().isRollover()) {
					g.setColor(active ? SELECTED : HOVER);
					g.fillRoundRect(0, 0, w, h, 10, 10);
				}
				g.setFont(b.getFont());
				FontMetrics fm = g.getFontMetrics();
				int textWidth = fm.stringWidth(label);
				int ix = (w - (stacked || iconsOnly ? 16 : 21 + textWidth)) / 2;
				int iy = stacked && !iconsOnly ? (h - 18 - fm.getHeight()) / 2 : (h - 16) / 2;
				Color ink = !b.isEnabled() ? new Color(0x899CAF) : active ? TEAL : INK;
				g.setColor(ink);
				if (!iconsOnly) {
					int tx = stacked ? (w - textWidth) / 2 : ix + 21;
					int ty = stacked ? iy + 18 : (h - fm.getHeight()) / 2;
					g.drawString(label, tx, ty + fm.getAscent());
				}
				g.translate(ix, iy);
				g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
				symbol(g, symbol);
			} finally {
				g.dispose();
			}
		}
	}

	private static void path(Graphics2D g, int... xy) {
		Path2D line = new Path2D.Float();
		line.moveTo(xy[0], xy[1]);
		for (int i = 2; i < xy.length; i += 2) {
			line.lineTo(xy[i], xy[i + 1]);
		}
		g.draw(line);
	}

	private static void symbol(Graphics2D g, String id) {
		switch (id) {
			case "_tool_edit":
				path(g, 2,1, 14,7, 9,8, 12,13, 10,14, 7,9, 4,13, 2,1);
				break;
			case "_tool_set":
				path(g, 6,8, 12,2, 14,2, 14,4, 8,10);
				g.drawArc(3,8,5,5,0,210);
				path(g, 3,11, 2,14, 6,13, 8,11);
				break;
			case "_tool_fill":
				g.drawRect(1,2,3,3);
				g.drawRect(12,11,3,3);
				path(g, 5,3, 13,3, 13,10);
				path(g, 2,6, 2,13, 11,13);
				break;
			case "_tool_paint":
				path(g, 1,13, 6,3, 9,9, 11,6, 15,13, 1,13);
				path(g, 4,8, 6,7, 8,8);
				break;
			case "_tool_prop":
				path(g, 8,1, 3,7, 5,7, 2,11, 14,11, 11,7, 13,7, 8,1);
				g.drawLine(8,11,8,15);
				break;
			case "_tool_npc":
				g.drawOval(5,1,6,6);
				g.drawArc(2,9,12,10,0,180);
				break;
			case "_tool_warp":
				path(g, 3,6, 3,2, 13,2, 13,14, 3,14, 3,11);
				path(g, 1,8, 10,8, 7,5);
				g.drawLine(10,8,7,11);
				break;
			case "_tool_trigger":
				path(g, 9,1, 3,9, 7,9, 6,15, 13,6, 9,6, 9,1);
				break;
			case "_tool_cam":
				path(g, 1,5, 5,5, 6,3, 10,3, 11,5, 15,5, 15,13, 1,13, 1,5);
				g.drawOval(6,7,4,4);
				break;
			case "_tool_geo":
				path(g, 2,12, 7,3, 14,12, 2,12);
				for (int x : new int[]{2, 7, 14}) {
					g.fillRect(x - 1, x == 7 ? 1 : 10, 3, 4);
				}
				break;
			case "undo":
			case "redo":
				if (id.equals("redo")) {
					g.translate(16, 0);
					g.scale(-1, 1);
				}
				path(g, 5,2, 2,5, 5,8);
				g.drawLine(2,5,10,5);
				g.drawArc(6,5,8,8,-90,180);
				g.drawLine(6,13,10,13);
				break;
			case "view":
				path(g, 2,5, 8,1, 14,5, 14,12, 8,15, 2,12, 2,5, 8,8, 14,5);
				g.drawLine(8,8,8,15);
				break;
			case "fog":
				g.drawLine(2,4,13,4);
				g.drawLine(5,8,15,8);
				g.drawLine(1,12,11,12);
				break;
		}
	}

	/** The window says which view is up (F2/F3, or its answer to the toggle). */
	public void setView3D(boolean on) {
		view3D.setSelected(on);
	}

	/** The window says whether the view is hiding fog, the same way it does for 2D/3D. */
	public void setFogSuppressed(boolean suppressed) {
		fogOff.setSelected(suppressed);
	}

	/** Map > Map Builder: the painter is a tool here, so pick it. */
	public void selectPaintTool() {
		tool("paint").doClick(0);
	}

	/** Picking a tile template in TileEditForm switches to the Set tool. */
	public void selectSetTool() {
		tool("set").doClick(0);
	}

	/** What the label says right now, e.g. "Current tool: Edit". */
	public String currentToolText() {
		return currentTool.getText();
	}

	private JRadioButton tool(String command) {
		for (JRadioButton b : tools) {
			if (command.equals(b.getActionCommand())) {
				return b;
			}
		}
		throw new IllegalArgumentException("no tool button for " + command);
	}

	/** The zone's history these buttons take back from and put again. */
	private final UndoHistory history;

	/** Enabled exactly when there is something to do, saying what (the history calls this on every change). */
	private void refreshUndoRedo() {
		undo.setEnabled(history.canUndo());
		redo.setEnabled(history.canRedo());
		undo.setToolTipText(history.canUndo() ? "Undo " + history.undoName() + " (Ctrl+Z)" : "Nothing to undo (Ctrl+Z)");
		redo.setToolTipText(history.canRedo() ? "Redo " + history.redoName() + " (Ctrl+Y)" : "Nothing to redo (Ctrl+Y)");
	}
}
