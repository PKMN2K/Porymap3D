package ctrmap.humaninterface;

import ctrmap.util.Selections;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntSupplier;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.ComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.ListDataEvent;
import javax.swing.event.ListDataListener;

/**
 * Porymap3D's persistent map list. Opening a row uses the same save prompts,
 * zone loader and undo handling as opening it through the original combo.
 *
 * <p>Not: {@link ZoneBrowserPane} - that pane lets you preview candidates
 * without loading them. The narrow sidebar opens the chosen map directly.
 */
public final class MapBrowser extends JPanel {
	private static final Color INK = new Color(0x172D48);
	private static final Color MUTED = new Color(0x53687E);
	private static final Color TEAL = new Color(0x087D79);
	private static final Color HIGHLIGHT = new Color(0xE1F4F0);
	private static final Color PAPER = new Color(0xF5F8FB);
	private static final Color LINE = new Color(0xD5DFE9);

	private final JComboBox<?> zones;
	private final IntSupplier openIndex;
	private final javax.swing.JCheckBox added = new javax.swing.JCheckBox("Added maps");
	private boolean oras;
	private final List<Integer> slots = new ArrayList<>();
	private final JList<String> maps = new JList<>();
	private final JLabel count = new JLabel();
	private final JLabel empty = new JLabel("", SwingConstants.CENTER);
	private final CardLayout layout = new CardLayout();
	private final JPanel body = new JPanel(layout);
	private final JButton clear = new JButton("×");
	private final JTextField search = new JTextField() {
		@Override protected void paintComponent(Graphics g) {
			super.paintComponent(g);
			if (getText().isEmpty()) {
				g.setColor(MUTED);
				g.setFont(getFont());
				g.drawString("Search maps or #ID", getInsets().left,
						(getHeight() - g.getFontMetrics().getHeight()) / 2 + g.getFontMetrics().getAscent());
			}
		}
	};
	private boolean pending;
	private boolean changing;
	private boolean opening;

	public MapBrowser(JComboBox<?> zones) {
		this(zones, zones::getSelectedIndex);
	}

	/** Supply the actual open slot, or -1 if the editor has no open zone.
	 * The combo can still be on a pending or cancelled selection. */
	public MapBrowser(JComboBox<?> zones, IntSupplier openIndex) {
		super(new BorderLayout());
		this.zones = zones;
		this.openIndex = openIndex;
		setPreferredSize(new Dimension(216, 360));
		setMinimumSize(new Dimension(148, 110));
		setBackground(PAPER);
		setBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, LINE));
		add(header(), BorderLayout.NORTH);

		maps.setName("mapList");
		maps.getAccessibleContext().setAccessibleName("Maps");
		maps.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		maps.setFixedCellHeight(31);
		maps.setFixedCellWidth(1); // Stretch to viewport. Long names get an ellipsis and tooltip.
		maps.setBackground(PAPER);
		maps.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		maps.setToolTipText("Open map");
		maps.setCellRenderer(new Row());
		Selections.onSettled(maps, () -> {
			if (!changing && !opening) {
				openRow(maps.getSelectedIndex());
			}
		});
		JScrollPane scroll = new JScrollPane(maps, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
				JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
		scroll.setBorder(null);
		scroll.getViewport().setBackground(PAPER);
		body.setBackground(PAPER);
		body.add(scroll, "maps");
		empty.setForeground(MUTED);
		empty.setFont(empty.getFont().deriveFont(Font.PLAIN, 12f));
		empty.setVerticalAlignment(SwingConstants.TOP);
		empty.setBorder(BorderFactory.createEmptyBorder(18, 4, 0, 4));
		body.add(empty, "empty");
		add(body, BorderLayout.CENTER);

		ListDataListener updates = new ListDataListener() {
			@Override public void intervalAdded(ListDataEvent e) { scheduleRefresh(); }
			@Override public void intervalRemoved(ListDataEvent e) { scheduleRefresh(); }
			@Override public void contentsChanged(ListDataEvent e) { scheduleRefresh(); }
		};
		zones.getModel().addListDataListener(updates);
		zones.addPropertyChangeListener("model", event -> {
			((ComboBoxModel<?>) event.getOldValue()).removeListDataListener(updates);
			zones.getModel().addListDataListener(updates);
			scheduleRefresh();
		});
		refresh();
	}

	private JPanel header() {
		JPanel top = new JPanel(new BorderLayout(0, 10));
		top.setOpaque(false);
		top.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, LINE),
				BorderFactory.createEmptyBorder(14, 12, 10, 12)));
		JLabel title = new JLabel("Maps");
		title.setForeground(INK);
		title.setFont(title.getFont().deriveFont(Font.BOLD, 16f));
		top.add(title, BorderLayout.CENTER);
		count.setForeground(TEAL);
		count.setFont(count.getFont().deriveFont(Font.BOLD, 12f));
		top.add(count, BorderLayout.EAST);

		JPanel filter = new JPanel(new BorderLayout());
		filter.setBackground(Color.WHITE);
		filter.setBorder(BorderFactory.createLineBorder(LINE));
		search.setName("mapSearch");
		search.getAccessibleContext().setAccessibleName("Search maps by name or zone number");
		search.setToolTipText("Search by name or #ID. Enter opens the first match. Esc clears the filter.");
		search.setFont(search.getFont().deriveFont(Font.PLAIN, 12f));
		search.setBorder(BorderFactory.createEmptyBorder(7, 8, 7, 0));
		search.setForeground(INK);
		search.setBackground(Color.WHITE);
		search.setSelectionColor(HIGHLIGHT);
		search.setSelectedTextColor(INK);
		search.getDocument().addDocumentListener(new DocumentListener() {
			@Override public void insertUpdate(DocumentEvent e) { refresh(); }
			@Override public void removeUpdate(DocumentEvent e) { refresh(); }
			@Override public void changedUpdate(DocumentEvent e) { refresh(); }
		});
		search.addActionListener(e -> openRow(0));
		search.getInputMap().put(KeyStroke.getKeyStroke("ESCAPE"), "clearMapSearch");
		search.getActionMap().put("clearMapSearch", new AbstractAction() {
			@Override public void actionPerformed(ActionEvent e) { search.setText(""); }
		});
		filter.add(search, BorderLayout.CENTER);
		clear.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 8));
		clear.setFont(clear.getFont().deriveFont(Font.PLAIN, 16f));
		clear.setContentAreaFilled(false);
		clear.setForeground(MUTED);
		clear.setToolTipText("Clear search");
		clear.addActionListener(e -> {
			search.setText("");
			focusSearch();
		});
		filter.add(clear, BorderLayout.EAST);
		JPanel filters = new JPanel(new BorderLayout(0, 4));
		filters.setOpaque(false);
		filters.add(filter);
		added.setOpaque(false);
		added.setVisible(false);
		added.setForeground(INK);
		added.setToolTipText("Show all added zone IDs including spare maps");
		added.addActionListener(e -> refresh());
		filters.add(added, BorderLayout.SOUTH);
		top.add(filters, BorderLayout.SOUTH);
		return top;
	}

	public void setOras(boolean enabled) {
		oras = enabled;
		if (!enabled) added.setSelected(false);
		refresh();
	}

	public void reveal(int id) {
		if (id < ctrmap.formats.codepatch.ZoneLimitPatch.BASE_ZONES) added.setSelected(false);
		search.setText("");
		refresh();
	}

	public void focusSearch() {
		search.requestFocusInWindow();
		search.selectAll();
	}

	private void openRow(int row) {
		if (opening || row < 0 || row >= slots.size()) {
			return;
		}
		int slot = slots.get(row);
		if (slot >= zones.getItemCount() || slot == openIndex.getAsInt()) {
			return;
		}
		// A new workspace may have replaced the model this event loop.
		if (!maps.getModel().getElementAt(row).equals(String.valueOf(zones.getItemAt(slot)))) {
			refresh();
			return;
		}
		opening = true;
		try {
			zones.setSelectedIndex(slot);
		} finally {
			opening = false;
			syncSelection();
		}
	}

	// ZoneLoadingPanel repopulates the dropdown one item at a time. One EDT
	// callback per batch keeps the sidebar linear in the number of zones.
	private void scheduleRefresh() {
		if (!pending) {
			pending = true;
			SwingUtilities.invokeLater(() -> {
				if (pending) {
					refresh();
				}
			});
		}
	}

	/** Refresh after a zone load, including changes made outside this panel. */
	public void refresh() {
		pending = false;
		String query = search.getText().trim().toLowerCase(Locale.ROOT);
		clear.setVisible(!search.getText().isEmpty());
		int total = zones.getItemCount();
		int stock = ctrmap.formats.codepatch.ZoneLimitPatch.BASE_ZONES;
		added.setVisible(oras && total > stock);
		int first = added.isVisible() && added.isSelected() ? stock : 0;
		slots.clear();
		int exact = -1;
		try {
			exact = Integer.parseInt(query.startsWith("#") ? query.substring(1) : query);
		} catch (NumberFormatException ignored) {
			// A partial name is the other supported query.
		}
		if (exact >= first && exact < total) {
			slots.add(exact);
		}
		if (!query.startsWith("#")) {
			for (int i = first; i < total; i++) {
				if (i != exact && (query.isEmpty() || name(String.valueOf(zones.getItemAt(i)), i)
						.toLowerCase(Locale.ROOT).contains(query))) {
					slots.add(i);
				}
			}
		}
		String[] labels = new String[slots.size()];
		for (int i = 0; i < labels.length; i++) {
			labels[i] = String.valueOf(zones.getItemAt(slots.get(i)));
		}
		changing = true;
		try {
			maps.setListData(labels);
		} finally {
			changing = false;
		}
		count.setText(query.isEmpty() && first == 0 ? Integer.toString(total) : slots.size() + " / " + total);
		empty.setText(total == 0 ? "No maps loaded" : "No matching maps");
		layout.show(body, slots.isEmpty() ? "empty" : "maps");
		syncSelection();
	}

	private void syncSelection() {
		changing = true;
		try {
			int row = slots.indexOf(openIndex.getAsInt());
			if (row >= 0) {
				maps.setSelectedIndex(row);
				maps.ensureIndexIsVisible(row);
			} else {
				maps.clearSelection();
				if (!slots.isEmpty()) {
					maps.ensureIndexIsVisible(0);
				}
			}
		} finally {
			changing = false;
		}
	}

	private static String name(String label, int slot) {
		String suffix = " - " + slot;
		return label.endsWith(suffix) ? label.substring(0, label.length() - suffix.length()) : label;
	}

	private final class Row extends JPanel implements javax.swing.ListCellRenderer<String> {
		private final JLabel id = new JLabel("", SwingConstants.RIGHT);
		private final JLabel title = new JLabel();

		Row() {
			super(new BorderLayout(10, 0));
			id.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
			id.setPreferredSize(new Dimension(32, 20));
			title.putClientProperty("html.disable", Boolean.TRUE);
			add(id, BorderLayout.WEST);
			add(title, BorderLayout.CENTER);
		}

		@Override public JPanel getListCellRendererComponent(JList<? extends String> list,
				String text, int index, boolean selected, boolean focused) {
			int slot = slots.get(index);
			id.setText(Integer.toString(slot));
			id.setForeground(selected ? TEAL : MUTED);
			title.setText(name(text, slot));
			title.setForeground(selected ? TEAL : INK);
			title.setFont(list.getFont().deriveFont(selected ? Font.BOLD : Font.PLAIN, 12f));
			setBackground(selected ? HIGHLIGHT : PAPER);
			setBorder(BorderFactory.createCompoundBorder(
					BorderFactory.createMatteBorder(0, 3, 0, 0, selected ? TEAL : PAPER),
					BorderFactory.createEmptyBorder(0, 2, 0, 6)));
			setToolTipText(text);
			return this;
		}
	}
}
