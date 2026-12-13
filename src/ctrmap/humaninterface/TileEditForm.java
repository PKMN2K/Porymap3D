package ctrmap.humaninterface;

import ctrmap.Workspace;
import ctrmap.formats.tilemap.EditorTileset;
import ctrmap.formats.tilemap.TileTemplate;
import ctrmap.formats.tilemap.Tilemap;
import ctrmap.humaninterface.tools.EditTool;
import ctrmap.humaninterface.tools.FillTool;
import ctrmap.humaninterface.tools.SetTool;
import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Locale;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.JSpinner;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ChangeListener;

/**
 * CM2D tile editor database accessor.
 */
public class TileEditForm extends javax.swing.JPanel implements TileInspector {

	private boolean isLocked = false;
    private boolean inspecting;
    private final JList<TileTemplate> all = new JList<>();
    private final JTextField find = new JTextField();
    private boolean syncing;
    private int brush = 0x20000000;
    private final JLabel selected = EditorDesk.label("Walkable ground",13,true,EditorDesk.INK);
    private final JLabel code = EditorDesk.label("",11,false,EditorDesk.MUTED);
    private final ctrmap.humaninterface.tools.ToolSelection tools;
    private final Runnable pickSetTool;
	private boolean suppressListEvents = false;
	private DefaultListModel<String> currentListModel = new DefaultListModel<>();
	private DefaultListModel<String>[] models = new DefaultListModel[13];
	public EditorTileset tileset;

	/**
	 * The map view, handed in AS ITSELF.
	 *
	 * <p>A narrower interface was weighed and rejected for the reason
	 * {@code ToolHost.map()} already gives: this class uses enough of the panel
	 * that naming a capability per member would be a longer way of writing
	 * TileMapPanel. What matters for the standard is that it is HANDED one and
	 * could be handed a different one - which a suite now does - rather than
	 * reaching into the main window for the only one that exists.
	 */
	private final TileMapPanel map;

	/**
	 * Creates new form TileEditForm
	 *
	 * @param tools which tool the editor is holding, handed in: this class only asks. Its listeners keep
	 *              this and {@code pickSetTool}; nothing else here does, so neither is a field (F204)
	 * @param pickSetTool asks the tool row to pick the Set tool. A RUNNABLE AND NOT THE TOOLBAR, and this is
	 *              a real construction cycle rather than a shortcut: the tool row is built from the mouse
	 *              router, which is built from the tool box, which is built over THIS form. No order hands
	 *              one to the other. And it cannot be replaced by {@code tools}: selectSetTool() is
	 *              tool("set").doClick(), which also moves the radio group's visual state; switching the
	 *              tool alone would leave the row showing a different tool than the one that is up.
	 */
	public TileEditForm(ctrmap.humaninterface.tools.ToolSelection tools, Runnable pickSetTool,
			TileMapPanel map) {
		this.map = map;
        this.tools = tools;
        this.pickSetTool = pickSetTool;
		if (pickSetTool == null) {
			throw new IllegalArgumentException("the tile inspector must be handed a way to pick the Set tool");
		}
		initComponents();
		for (JSpinner b : new JSpinner[]{byte0, byte1, byte2, byte3}) {
			Forms.bound(b, 0, 0xFF);
		}
		byte0.setName("0");
		byte1.setName("1");
		byte2.setName("2");
		byte3.setName("3");
		tileset = Workspace.getTileset();
		ctrmap.util.Selections.onSettled(tileList, () -> {
			if (suppressListEvents || tileList.getSelectedValue() == null) {
				return;
			}
			TileTemplate t = tileset.getTemplate(parseCat1(), parseCat2(), tileList.getSelectedValue());
			if (t == null) {
				return;
			}
			int binary = t.binary;
			//picking from the palette with NO tile selected = choosing a BRUSH:
			//switch to the Set (paint) tool so the choice sticks and click/drag
			//paints it (with the Edit tool the panel is a hover-live inspector,
			//which used to silently discard the pick as the mouse crossed the map)
			if (tools.current() instanceof EditTool && Selector.selTileX == -1) {
				String name = tileList.getSelectedValue();
				int c1 = t.cat1, c2 = t.cat2;
				suppressListEvents = true;
				pickSetTool.run();
				restoreCats(c1, c2);
				showListModel();
				tileList.setSelectedValue(name, true);
				suppressListEvents = false;
			}
			byte0.setValue((binary >>> 24) & 0xFF);
			byte1.setValue((binary >>> 16) & 0xFF);
			byte2.setValue((binary >>> 8) & 0xFF);
			byte3.setValue(binary & 0xFF);
		});
		//palette previews: each entry shows the color it paints on the map view,
		//with the raw bytes in its tooltip
		tileList.setCellRenderer(new javax.swing.DefaultListCellRenderer() {
			@Override
			public java.awt.Component getListCellRendererComponent(javax.swing.JList<?> list, Object value,
					int index, boolean isSelected, boolean cellHasFocus) {
				javax.swing.JLabel l = (javax.swing.JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
				TileTemplate t = tileset.getTemplate(parseCat1(), parseCat2(), String.valueOf(value));
				if (t != null) {
					l.setIcon(new SwatchIcon(t.color));
					l.setToolTipText(String.format("bytes %02X %02X %02X %02X - painted in this color on the map",
							(t.binary >>> 24) & 0xFF, (t.binary >>> 16) & 0xFF, (t.binary >>> 8) & 0xFF, t.binary & 0xFF));
				} else {
					l.setIcon(null);
					l.setToolTipText(null);
				}
				return l;
			}
		});
		javax.swing.ToolTipManager.sharedInstance().registerComponent(tileList);
		tileList.setToolTipText("Tile types: pick one to PAINT with (switches to the Set tool when no tile is selected).");
		btnUpdate.setText("Re-apply bytes");
		btnUpdate.setToolTipText("Writes the byte values above again - to the selected tile (Edit tool) or into the brush (Set/Fill). Use it when a typed value did not register.");
		byte0.setToolTipText("Byte 0 - terrain class; bit 0 set = impassable");
		byte1.setToolTipText("Byte 1 - overlay / secret-base flag");
		byte2.setToolTipText("Byte 2 - surface skin (footstep sound, ripples, tint)");
		byte3.setToolTipText("Byte 3 - behavior (encounters, warps, ledges...)");
		rebuildCategories();
        JSpinner.DefaultEditor edt = (JSpinner.DefaultEditor) byte0.getEditor();
		edt.getTextField().setFormatterFactory(new Forms.HexFormatterFactory(0, 0xFF));
		edt = (JSpinner.DefaultEditor) byte1.getEditor();
		edt.getTextField().setFormatterFactory(new Forms.HexFormatterFactory(0, 0xFF));
		edt = (JSpinner.DefaultEditor) byte2.getEditor();
		edt.getTextField().setFormatterFactory(new Forms.HexFormatterFactory(0, 0xFF));
		edt = (JSpinner.DefaultEditor) byte3.getEditor();
		edt.getTextField().setFormatterFactory(new Forms.HexFormatterFactory(0, 0xFF));

		ChangeListener rawDataChangeListener = new ChangeListener() {
			@Override
			public void stateChanged(ChangeEvent e) {
				ctrmap.humaninterface.tools.AbstractTool tool = tools.current();
				if (inspecting) return;
				int b = ((int)byte0.getValue()<<24) | ((int)byte1.getValue()<<16)
					| ((int)byte2.getValue()<<8) | (int)byte3.getValue();
				if (tool instanceof SetTool || tool instanceof FillTool) brush = b;
				syncBrush(b);
				if (tool instanceof EditTool) {
					if (Selector.selTileX != -1) {
						Tilemap region = map.getRegionForTile(Selector.selTileX, Selector.selTileY);
						if (region == null) {
							return;
						}
						JSpinner src = (JSpinner) e.getSource();
						//NOTHING TO RECORD (F209): the zone's history reads the region's tiles around the
						//gesture that changed them. This called a static tile history by hand.
						byte[] tuple = region.getTileData(Selector.selTileX % 40, Selector.selTileY % 40).clone();
						tuple[src.getName().charAt(0) - '0'] = ((Integer) src.getValue()).byteValue();
						region.setTileData(Selector.selTileX % 40, Selector.selTileY % 40, tuple);   //marks and paints it (census L.39)
						map.scaleImage(map.tilemapScale);
						showTile(Selector.selTileX, Selector.selTileY, true);
					}
				} else if (tool instanceof SetTool) {
					((SetTool) tool).actTileData = new byte[]{((Integer) byte0.getValue()).byteValue(), ((Integer) byte1.getValue()).byteValue(),
						((Integer) byte2.getValue()).byteValue(), ((Integer) byte3.getValue()).byteValue()};
				} else if (tool instanceof FillTool) {
					FillTool t = (FillTool) tool;
					t.actTileData = new byte[]{((Integer) byte0.getValue()).byteValue(), ((Integer) byte1.getValue()).byteValue(),
						((Integer) byte2.getValue()).byteValue(), ((Integer) byte3.getValue()).byteValue()};
					int startX = Math.min(t.originX, t.lastX);
					int startY = Math.min(t.originY, t.lastY);
					if (!t.locked || startX == -1) {
						return;
					}
					int width = Math.abs(t.lastX - t.originX);
					int height = Math.abs(t.lastY - t.originY);
					//the whole fill is one gesture, so one undo step - read, not recorded (F209)
					for (int x = 0; x < width + 1; x++) {
						for (int y = 0; y < height + 1; y++) {
							Tilemap reg = map.getRegionForTile(startX + x, startY + y);
							if (reg != null){
								reg.setTileData((startX + x) % 40, (startY + y) % 40, t.actTileData);
							}
						}
					}
					//each tile painted itself (census L.39): this repainted every region of the map behind a progress dialog
					map.scaleImage(map.tilemapScale);
				}
				//THE REPAINT REQUEST THAT USED TO SIT HERE IS GONE, NOT REWIRED. It was the
				//same bare inherited JComponent.firePropertyChange the prop editor had, and
				//it reached nobody for the same reason - nothing listens to this form. The
				//difference is that here there is nothing behind it to recover: every branch
				//above that changes what is on screen already repaints through the map view
				//this form was handed (Edit calls map.scaleImage, Fill calls map.updateAll,
				//and both end in viewport.repaint()), and the Set branch only loads the
				//stamp the tool will paint with, which is drawn nowhere. Giving it a live
				//receiver would have ADDED a full-window repaint to every spinner tick,
				//including the branch that changes nothing; deleting it keeps today's
				//behaviour exactly and stops the line claiming to ask for something it never
				//asked for. theTileInspectorAsksForNoRepaintOfItsOwn, in EditToolGuardsTest,
				//is what would notice it coming back.
			}
		};

		byte0.addChangeListener(rawDataChangeListener);
		byte1.addChangeListener(rawDataChangeListener);
		byte2.addChangeListener(rawDataChangeListener);
		byte3.addChangeListener(rawDataChangeListener);
        buildPalette();
        syncBrush(brush);
    }

    private void rebuildCategories() {
        for (int i = 0; i < 13; i++) {
			models[i] = new DefaultListModel<>();
		}
		for (int i = 0; i < tileset.tiles.length; i++) {
			TileTemplate tile = tileset.tiles[i];
			models[tile.cat1 * 4 + tile.cat2].addElement(tile.name);
		}

		showListModel();
    }

    public void reloadTileset(boolean practice) {
        if (practice) {
            try {
                tileset = new EditorTileset(ctrmap.resources.ResourceAccess.getStream("OrasTileset.mets"));
            } catch (java.io.IOException ex) {
                throw new IllegalStateException("The ORAS movement palette is missing.", ex);
            }
        } else {
            tileset = Workspace.getTileset();
        }
        rebuildCategories();
        filter();
        brush = 0x20000000;
        if (tileset.tiles.length > 0 && "Unknown".equals(tileset.getTemplate(brush).name)) brush = tileset.tiles[0].binary;
        syncBrush(brush);
    }

    private void buildPalette() {
        // Preserve the category and raw-byte controls as an advanced inspector.
        removeAll();
        setLayout(new BorderLayout());
        setPreferredSize(new Dimension(274, 460));
        setMinimumSize(new Dimension(220, 240));
        setBorder(BorderFactory.createEmptyBorder(13,12,10,12));
        add(EditorDesk.label("Movement tiles",16,true,EditorDesk.INK), BorderLayout.NORTH);

        JTabbedPane tabs = new JTabbedPane();
        JPanel quick = new JPanel(new BorderLayout(0,8));
        quick.setBorder(BorderFactory.createEmptyBorder(8,0,4,0));
        find.putClientProperty("JTextField.placeholderText","Filter tiles");
        find.setName("tileFilter");
        find.getAccessibleContext().setAccessibleName("Filter movement tiles");
        find.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) {filter();}
            public void removeUpdate(DocumentEvent e) {filter();}
            public void changedUpdate(DocumentEvent e) {filter();}
        });
        find.addActionListener(e -> { if (all.getModel().getSize() > 0) choose(all.getModel().getElementAt(0)); });
        quick.add(find,BorderLayout.NORTH);
        all.setName("movementTiles");
        all.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        all.setFixedCellHeight(34);
        all.setFixedCellWidth(1);
        all.setSelectionBackground(new Color(0xdaf3ed));
        all.setSelectionForeground(EditorDesk.TEAL);
        all.setCellRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list,Object value,int i,boolean sel,boolean focus) {
                TileTemplate t = (TileTemplate)value;
                JLabel l = (JLabel)super.getListCellRendererComponent(list,t.name,i,sel,false);
                l.setIcon(TileSymbols.icon(t.binary,t.color,22));
                l.setIconTextGap(10);
                l.setBorder(BorderFactory.createEmptyBorder(3,8,3,5));
                l.setForeground(sel ? EditorDesk.TEAL : EditorDesk.INK);
                l.setFont(list.getFont().deriveFont(sel ? Font.BOLD : Font.PLAIN,13f));
                l.setToolTipText(t.name + "    " + bytes(t.binary));
                return l;
            }
        });
        all.setToolTipText("Select a movement tile");
        ctrmap.util.Selections.onSettled(all, () -> {
            if (!syncing && all.getSelectedValue() != null) choose(all.getSelectedValue());
        });
        all.addMouseListener(new java.awt.event.MouseAdapter(){
            @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                // Clicking the already highlighted tile also picks up the brush.
                int i = all.locationToIndex(e.getPoint());
                if (tools.current() instanceof EditTool && i >= 0 && all.getCellBounds(i,i).contains(e.getPoint()))
                    choose(all.getModel().getElementAt(i));
            }
        });
        JScrollPane palette = new JScrollPane(all);
        palette.setBorder(BorderFactory.createLineBorder(EditorDesk.RULE));
        quick.add(palette,BorderLayout.CENTER);
        tabs.addTab("Palette",quick);

        JPanel detail = new JPanel();
        detail.setLayout(new BoxLayout(detail,BoxLayout.Y_AXIS));
        detail.add(Box.createVerticalStrut(12));
        detail.add(tileId);
        detail.add(Box.createVerticalStrut(8));
        JPanel values = new JPanel(new GridLayout(1,4,3,0));
        values.setMaximumSize(new Dimension(600,30));
        for (JSpinner sp : new JSpinner[]{byte0,byte1,byte2,byte3}) values.add(sp);
        detail.add(values);
        detail.add(btnUpdate);
        JPanel categories = new JPanel(new GridLayout(0,2,0,2));
        categories.setMaximumSize(new Dimension(600,104));
        for (JRadioButton b : new JRadioButton[]{normal,water,action,cat2b1,cat2b2,cat2b3,cat2b4}) {
            b.setHorizontalAlignment(SwingConstants.LEFT);
            categories.add(b);
        }
        detail.add(categories);
        detail.add(listScrollPane);
        tabs.addTab("Tile data",detail);
        add(tabs, BorderLayout.CENTER);
        JPanel badge = new JPanel(new BorderLayout(8,3));
        badge.setBorder(BorderFactory.createEmptyBorder(8,3,3,3));
        badge.add(selected,BorderLayout.NORTH);
        badge.add(code,BorderLayout.SOUTH);
        add(badge,BorderLayout.SOUTH);
        filter();
    }

    private static String bytes(int b) {
        return String.format("%02X   %02X   %02X   %02X",b>>>24,b>>>16 & 255,b>>>8 & 255,b & 255);
    }

    private void filter() {
        String q = find.getText().trim().toLowerCase(Locale.ROOT);
        ArrayList<TileTemplate> items = new ArrayList<>();
        for (TileTemplate t : tileset.tiles)
            if (t.name.toLowerCase(Locale.ROOT).contains(q) || String.format("%08x",t.binary).contains(q)) items.add(t);
        final java.util.List<String> first = java.util.Arrays.asList("Walkable ground","Tall grass","Sand","Blocked","Water","Waterfall","Boardwalk","Indoor floor","Furniture");
        items.sort(Comparator.comparingInt(t -> first.contains(t.name) ? first.indexOf(t.name) : first.size()));
        syncing = true;
        try { all.setListData(items.toArray(new TileTemplate[0])); }
        finally { syncing = false; }
        syncBrush(brush);
    }

    private void choose(TileTemplate t) {
        brush = t.binary;
        if (tools.current() instanceof EditTool) pickSetTool.run();
        if (tools.current() instanceof FillTool) {
            FillTool fill = (FillTool)tools.current();
            fill.clearRectangle();
            map.repaint();
        }
        writeBrush(brush);
    }

    private void writeBrush(int b) {
        byte0.setValue(b>>>24);
        byte1.setValue(b>>>16 & 255);
        byte2.setValue(b>>>8 & 255);
        byte3.setValue(b & 255);
        byte[] data = new byte[]{(byte)(b>>>24),(byte)(b>>>16),(byte)(b>>>8),(byte)b};
        if (tools.current() instanceof SetTool) ((SetTool)tools.current()).actTileData=data;
        if (tools.current() instanceof FillTool) ((FillTool)tools.current()).actTileData=data;
        syncBrush(b);
    }

    private void syncBrush(int b) {
        TileTemplate t = tileset.getTemplate(b);
        selected.setText(t.name);
        selected.setIcon(TileSymbols.icon(b,t.color,20));
        code.setText(bytes(b));
        syncing = true;
        try {
            for (int i=0; i<all.getModel().getSize(); i++) if (all.getModel().getElementAt(i).binary==b) {
                all.setSelectedIndex(i); return;
            }
            all.clearSelection();
        } finally {syncing=false;}
	}

	public void setTileLabel(String str) {
		tileId.setText(str);
	}

	private void setCat2Texts() {
		if (normal.isSelected()) {
			cat2b1.setText("Plain");
			cat2b2.setText("Encounters");
			cat2b3.setText("Puzzles");
			cat2b4.setText("Footprints");
			setCat2Enabled(true);
		} else if (water.isSelected()) {
			cat2b1.setText("Surf");
			cat2b2.setText("Waterfall");
			cat2b3.setText("Edge");
			cat2b4.setText("Edge2");
			setCat2Enabled(true);
		} else if (action.isSelected()) {
			cat2b1.setText("Trigger");
			cat2b2.setText("HM/Ride");
			cat2b3.setText("Sittables");
			cat2b4.setText("Rails");
			setCat2Enabled(true);
		} else {
			setCat2Enabled(false);
			cat2b1.setText("<N/A>");
			cat2b2.setText("<N/A>");
			cat2b3.setText("<N/A>");
			cat2b4.setText("<N/A>");
		}
	}

	/** Re-selects the category radios (cleared by makeTile) after a tool switch. */
	private void restoreCats(int c1, int c2) {
		switch (c1) {
			case 0: normal.setSelected(true); break;
			case 1: water.setSelected(true); break;
			case 2: action.setSelected(true); break;
		}
		setCat2Texts();
		switch (c2) {
			case 0: cat2b1.setSelected(true); break;
			case 1: cat2b2.setSelected(true); break;
			case 2: cat2b3.setSelected(true); break;
			case 3: cat2b4.setSelected(true); break;
		}
	}

	/** A small color-swatch icon for the tile-type palette list. */
	private static class SwatchIcon implements javax.swing.Icon {

		private final java.awt.Color color;

		SwatchIcon(java.awt.Color color) {
			this.color = color;
		}

		@Override
		public void paintIcon(java.awt.Component c, java.awt.Graphics g, int x, int y) {
			g.setColor(color);
			g.fillRect(x, y, 13, 13);
			g.setColor(java.awt.Color.DARK_GRAY);
			g.drawRect(x, y, 13, 13);
		}

		@Override
		public int getIconWidth() {
			return 15;
		}

		@Override
		public int getIconHeight() {
			return 14;
		}
	}

	private void setCat2Enabled(boolean b) {
		cat2b1.setEnabled(b);
		cat2b2.setEnabled(b);
		cat2b3.setEnabled(b);
		cat2b4.setEnabled(b);
	}

	private int parseCat1() {
		if (normal.isSelected()) {
			return 0;
		} else if (water.isSelected()) {
			return 1;
		} else if (action.isSelected()) {
			return 2;
		}
		return -1;
	}

	private int parseCat2() {
		if (cat2b1.isSelected()) {
			return 0;
		} else if (cat2b2.isSelected()) {
			return 1;
		} else if (cat2b3.isSelected()) {
			return 2;
		} else if (cat2b4.isSelected()) {
			return 3;
		}
		return -1;
	}

	private boolean showListModel() {
		int cat1 = parseCat1();
		int cat2 = parseCat2();
		int result = cat1 * 4 + cat2;
		if (cat1 == -1 || cat2 == -1) {
			result = 12;
		}
		tileList.setModel(models[result]);
		if (Selector.selTileX != -1 && result != 12) {
			//THE CURSOR OUTLIVES THE MAP IT WAS SET ON. Selector.selTileX/selTileY
			//are statics and nothing resets them when a zone is loaded - loadMatrix
			//clears the tile undo history and leaves the cursor exactly where it
			//was - so a tile picked on a wide matrix is still "selected" after a
			//switch to a smaller one. This line then indexed the NEW map with the
			//OLD coordinates: ArrayIndexOutOfBounds out of getRegionForTile when
			//the cell is off the new map, NullPointerException when the cell is on
			//it but holds no region. Either one came out of a category radio click,
			//on the event thread, and left the form half-updated with nothing but a
			//stack trace on stderr to show for it. The three other readers of this
			//same lookup in this file already fetch it into a local and check it;
			//this was the one that never did. No region under the cursor means
			//there is simply no template to highlight, which is not a failure.
			Tilemap region = Selector.selTileX < map.width && Selector.selTileY < map.height
					? map.getRegionForTile(Selector.selTileX, Selector.selTileY) : null;
			if (region != null) {
				//programmatic selection (inspector display) - must not trip the
				//pick-a-brush listener (which would switch tools on hover)
				suppressListEvents = true;
				tileList.setSelectedValue(tileset.getTemplate(ctrmap.util.Bytes.ba2int(region.getTileData(Selector.selTileX % 40, Selector.selTileY % 40))).name, true);
				suppressListEvents = false;
			}
		}
		return result != 12;
	}

	@Override
	public void showTile(int x, int y, boolean overrideLock) {
		if (!isLocked || overrideLock) {
			tileId.setText("Tile " + x + "x" + y);
			Tilemap region = map.getRegionForTile(x, y);
			if (region != null) {
				byte[] data = region.getTileData(x % 40, y % 40);
				inspecting = true;
                try {
                byte0.setValue((int) data[0] & 0xFF);
				byte1.setValue((int) data[1] & 0xFF);
				byte2.setValue((int) data[2] & 0xFF);
				byte3.setValue((int) data[3] & 0xFF);
				} finally { inspecting = false; }
                int dataInt = ctrmap.util.Bytes.ba2int(data);
                // Sampling reads the entire tuple without writing partial byte values
                // back to the preceding rectangle as each spinner changes.
                if (tools.current() instanceof SetTool) {
                    brush = dataInt;
                    ((SetTool)tools.current()).actTileData = data.clone();
                } else if (tools.current() instanceof FillTool) {
                    brush = dataInt;
                    ((FillTool)tools.current()).actTileData = data.clone();
                }
                syncBrush(dataInt);
				TileTemplate tile = tileset.getTemplate(dataInt);
				if (tile.name.equals("Unknown")) {
					cat1BtnGroup.clearSelection();
					cat2BtnGroup.clearSelection();
				} else {
					restoreCats(tile.cat1, tile.cat2);
				}
				setCat2Texts();
				if (showListModel() != false) {
					//programmatic (inspector) selection - must never trip the
					//pick-a-brush listener, which would hijack the Edit tool on hover
					suppressListEvents = true;
					tileList.setSelectedValue(tile.name, true);
					suppressListEvents = false;
				}
			} else {
				tileId.setText(tileId.getText() + " - Void");
			}
		}
	}

	public void makeTile() {
		Selector.unfocus(map);
		tileId.setText("New Tile");
		writeBrush(brush);
		cat1BtnGroup.clearSelection();
		cat2BtnGroup.clearSelection();
		showListModel();
	}

	@Override
	public void lockTile(boolean state) {
		isLocked = state;
	}

	/**
	 * This method is called from within the constructor to initialize the form.
	 * WARNING: Do NOT modify this code. The content of this method is always
	 * regenerated by the Form Editor.
	 */
	@SuppressWarnings("unchecked")
    // <editor-fold defaultstate="collapsed" desc="Generated Code">//GEN-BEGIN:initComponents
    private void initComponents() {

        cat1BtnGroup = new javax.swing.ButtonGroup();
        cat2BtnGroup = new javax.swing.ButtonGroup();
        tileId = new javax.swing.JLabel();
        byte0 = new javax.swing.JSpinner();
        byte1 = new javax.swing.JSpinner();
        byte2 = new javax.swing.JSpinner();
        byte3 = new javax.swing.JSpinner();
        normal = new javax.swing.JRadioButton();
        water = new javax.swing.JRadioButton();
        action = new javax.swing.JRadioButton();
        listScrollPane = new javax.swing.JScrollPane();
        tileList = new javax.swing.JList<>();
        cat2Panel = new javax.swing.JPanel();
        cat2b4 = new javax.swing.JRadioButton();
        cat2b2 = new javax.swing.JRadioButton();
        cat2b1 = new javax.swing.JRadioButton();
        cat2b3 = new javax.swing.JRadioButton();
        btnUpdate = new javax.swing.JButton();

        setAlignmentX(0.0F);
        setAlignmentY(0.0F);
        setMinimumSize(new java.awt.Dimension(300, 200));
        setPreferredSize(new java.awt.Dimension(300, 200));

        tileId.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        tileId.setText("No tile selected");

        byte0.setAlignmentX(0.0F);
        byte0.setMinimumSize(new java.awt.Dimension(40, 20));
        byte0.setPreferredSize(new java.awt.Dimension(40, 20));

        byte1.setAlignmentX(0.0F);
        byte1.setMinimumSize(new java.awt.Dimension(40, 20));
        byte1.setPreferredSize(new java.awt.Dimension(40, 20));

        byte2.setAlignmentX(0.0F);
        byte2.setMinimumSize(new java.awt.Dimension(40, 20));
        byte2.setPreferredSize(new java.awt.Dimension(40, 20));

        byte3.setAlignmentX(0.0F);
        byte3.setMinimumSize(new java.awt.Dimension(40, 20));
        byte3.setPreferredSize(new java.awt.Dimension(40, 20));

        cat1BtnGroup.add(normal);
        normal.setText("Normal");
        normal.setActionCommand("normal");
        normal.setHorizontalAlignment(javax.swing.SwingConstants.LEFT);
        normal.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                normalActionPerformed(evt);
            }
        });

        cat1BtnGroup.add(water);
        water.setText("Water");
        water.setActionCommand("water");
        water.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        water.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                waterActionPerformed(evt);
            }
        });

        cat1BtnGroup.add(action);
        action.setText("Action");
        action.setActionCommand("action");
        action.setHorizontalAlignment(javax.swing.SwingConstants.RIGHT);
        action.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                actionActionPerformed(evt);
            }
        });

        tileList.setModel(currentListModel);
        tileList.setSelectionMode(javax.swing.ListSelectionModel.SINGLE_SELECTION);
        tileList.setMaximumSize(new java.awt.Dimension(65535, 80));
        tileList.setMinimumSize(new java.awt.Dimension(32, 80));
        listScrollPane.setViewportView(tileList);

        cat2Panel.setAlignmentX(0.0F);
        cat2Panel.setPreferredSize(new java.awt.Dimension(270, 37));

        cat2BtnGroup.add(cat2b4);
        cat2b4.setText("<N/A>");
        cat2b4.setActionCommand("cat2b4");
        cat2b4.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        cat2b4.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                cat2b4ActionPerformed(evt);
            }
        });

        cat2BtnGroup.add(cat2b2);
        cat2b2.setText("<N/A>");
        cat2b2.setActionCommand("cat2b2");
        cat2b2.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        cat2b2.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                cat2b2ActionPerformed(evt);
            }
        });

        cat2BtnGroup.add(cat2b1);
        cat2b1.setText("<N/A>");
        cat2b1.setActionCommand("cat2b1");
        cat2b1.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        cat2b1.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                cat2b1ActionPerformed(evt);
            }
        });

        cat2BtnGroup.add(cat2b3);
        cat2b3.setText("<N/A>");
        cat2b3.setActionCommand("cat2b3");
        cat2b3.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        cat2b3.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                cat2b3ActionPerformed(evt);
            }
        });

        javax.swing.GroupLayout cat2PanelLayout = new javax.swing.GroupLayout(cat2Panel);
        cat2Panel.setLayout(cat2PanelLayout);
        cat2PanelLayout.setHorizontalGroup(
            cat2PanelLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(cat2PanelLayout.createSequentialGroup()
                .addContainerGap(javax.swing.GroupLayout.DEFAULT_SIZE, Short.MAX_VALUE)
                .addComponent(cat2b1)
                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                .addComponent(cat2b2)
                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                .addComponent(cat2b3)
                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                .addComponent(cat2b4)
                .addContainerGap(javax.swing.GroupLayout.DEFAULT_SIZE, Short.MAX_VALUE))
        );
        cat2PanelLayout.setVerticalGroup(
            cat2PanelLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(cat2PanelLayout.createSequentialGroup()
                .addContainerGap()
                .addGroup(cat2PanelLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.BASELINE)
                    .addComponent(cat2b1)
                    .addComponent(cat2b2)
                    .addComponent(cat2b3)
                    .addComponent(cat2b4))
                .addContainerGap())
        );

        btnUpdate.setText("Force apply");
        btnUpdate.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnUpdateActionPerformed(evt);
            }
        });

        javax.swing.GroupLayout layout = new javax.swing.GroupLayout(this);
        this.setLayout(layout);
        layout.setHorizontalGroup(
            layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(layout.createSequentialGroup()
                .addContainerGap()
                .addGroup(layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
                    .addComponent(cat2Panel, javax.swing.GroupLayout.DEFAULT_SIZE, 280, Short.MAX_VALUE)
                    .addGroup(layout.createSequentialGroup()
                        .addGap(0, 0, Short.MAX_VALUE)
                        .addGroup(layout.createParallelGroup(javax.swing.GroupLayout.Alignment.TRAILING)
                            .addGroup(layout.createSequentialGroup()
                                .addComponent(byte0, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                                .addGap(6, 6, 6)
                                .addComponent(byte1, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                                .addGap(6, 6, 6)
                                .addComponent(byte2, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                                .addGap(6, 6, 6)
                                .addComponent(byte3, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE))
                            .addGroup(javax.swing.GroupLayout.Alignment.LEADING, layout.createSequentialGroup()
                                .addComponent(normal)
                                .addGap(0, 0, 0)
                                .addComponent(water, javax.swing.GroupLayout.PREFERRED_SIZE, 64, javax.swing.GroupLayout.PREFERRED_SIZE)
                                .addGap(0, 0, 0)
                                .addComponent(action))
                            .addComponent(tileId, javax.swing.GroupLayout.PREFERRED_SIZE, 178, javax.swing.GroupLayout.PREFERRED_SIZE))
                        .addGap(0, 0, Short.MAX_VALUE))
                    .addGroup(javax.swing.GroupLayout.Alignment.TRAILING, layout.createSequentialGroup()
                        .addGap(0, 24, Short.MAX_VALUE)
                        .addGroup(layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING, false)
                            .addComponent(listScrollPane, javax.swing.GroupLayout.DEFAULT_SIZE, 233, Short.MAX_VALUE)
                            .addComponent(btnUpdate, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, Short.MAX_VALUE))
                        .addGap(0, 23, Short.MAX_VALUE)))
                .addContainerGap())
        );
        layout.setVerticalGroup(
            layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(layout.createSequentialGroup()
                .addComponent(tileId)
                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                .addGroup(layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
                    .addComponent(byte0, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                    .addComponent(byte1, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                    .addComponent(byte2, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                    .addComponent(byte3, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE))
                .addGap(0, 0, 0)
                .addGroup(layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
                    .addComponent(normal)
                    .addComponent(water)
                    .addComponent(action))
                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                .addComponent(cat2Panel, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                .addGap(0, 0, 0)
                .addComponent(listScrollPane, javax.swing.GroupLayout.DEFAULT_SIZE, 69, Short.MAX_VALUE)
                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                .addComponent(btnUpdate))
        );
    }// </editor-fold>//GEN-END:initComponents

    private void actionActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_actionActionPerformed
		setCat2Texts();
		showListModel();
    }//GEN-LAST:event_actionActionPerformed

    private void waterActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_waterActionPerformed
		setCat2Texts();
		showListModel();
    }//GEN-LAST:event_waterActionPerformed

    private void normalActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_normalActionPerformed
		setCat2Texts();
		showListModel();
    }//GEN-LAST:event_normalActionPerformed

    private void cat2b1ActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_cat2b1ActionPerformed
		showListModel();
    }//GEN-LAST:event_cat2b1ActionPerformed

    private void cat2b2ActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_cat2b2ActionPerformed
		showListModel();
    }//GEN-LAST:event_cat2b2ActionPerformed

    private void cat2b3ActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_cat2b3ActionPerformed
		showListModel();
    }//GEN-LAST:event_cat2b3ActionPerformed

    private void cat2b4ActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_cat2b4ActionPerformed
		showListModel();
    }//GEN-LAST:event_cat2b4ActionPerformed

    private void btnUpdateActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnUpdateActionPerformed
		byte0.getChangeListeners()[0].stateChanged(new ChangeEvent(byte0));
    }//GEN-LAST:event_btnUpdateActionPerformed

    // Variables declaration - do not modify//GEN-BEGIN:variables
    private javax.swing.JRadioButton action;
    private javax.swing.JButton btnUpdate;
    private javax.swing.JSpinner byte0;
    private javax.swing.JSpinner byte1;
    private javax.swing.JSpinner byte2;
    private javax.swing.JSpinner byte3;
    private javax.swing.ButtonGroup cat1BtnGroup;
    private javax.swing.ButtonGroup cat2BtnGroup;
    private javax.swing.JPanel cat2Panel;
    private javax.swing.JRadioButton cat2b1;
    private javax.swing.JRadioButton cat2b2;
    private javax.swing.JRadioButton cat2b3;
    private javax.swing.JRadioButton cat2b4;
    private javax.swing.JScrollPane listScrollPane;
    private javax.swing.JRadioButton normal;
    private javax.swing.JLabel tileId;
    private javax.swing.JList<String> tileList;
    private javax.swing.JRadioButton water;
    // End of variables declaration//GEN-END:variables
}
