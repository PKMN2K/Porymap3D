package ctrmap.humaninterface;

import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.image.BufferedImage;
import javax.swing.Icon;

/**
 * Small movement symbols for the ORAS palette. The map supplies the flat color.
 * All detail is drawn on transparent 14-pixel stamps, built once. Coordinates
 * vary repeated terrain without making it shimmer when the viewport scrolls.
 */
public final class TileSymbols {
	private static final int SIDE = 14;

	private TileSymbols() {}

	/** Zero-based coordinates in the original stamp. Every pixel is opaque or clear. */
	private static final class Stamp extends BufferedImage {
		Stamp() {
			super(SIDE, SIDE, BufferedImage.TYPE_INT_ARGB);
		}

		Stamp bar(int x, int y, int w, int h, int rgb) {
			for (int row = y; row < y + h; row++) {
				for (int col = x; col < x + w; col++) {
					setRGB(col, row, 0xFF000000 | rgb);
				}
			}
			return this;
		}

		Stamp turn(boolean right) {
			Stamp out = new Stamp();
			for (int y = 0; y < SIDE; y++) {
				for (int x = 0; x < SIDE; x++) {
					out.setRGB(right ? y : SIDE - 1 - y, right ? SIDE - 1 - x : x, getRGB(x, y));
				}
			}
			return out;
		}
	}

	private static Stamp pattern(int[] colors, String... rows) {
		Stamp stamp = new Stamp();
		for (int y = 0; y < rows.length; y++) {
			for (int x = 0; x < rows[y].length(); x++) {
				char c = rows[y].charAt(x);
				if (c != '.') {
					stamp.bar(x, y, 1, 1, colors[c - '1']);
				}
			}
		}
		return stamp;
	}

	private static Stamp crown(int rim, int leaf) {
		return pattern(new int[]{0x133E3D, 0x1D6350, leaf, rim, 0xAF8051},
			"......11......",
			"....113311....",
			"...13444331...",
			"...14433321...",
			"..1433333221..",
			".133322332221.",
			"..1143333211..",
			"..1443333321..",
			".143333233221.",
			"13332232222221",
			".122211222221.",
			"..1115511111..",
			".....1511.....",
			"....111111....");
	}

	private static final Stamp TREE = crown(0x7AB876, 0x34865F);
	private static final Stamp PINE = crown(0x67AC7C, 0x2D7657);
	private static final Stamp GRASS = pattern(new int[]{0x287253, 0x74BA62, 0xA4D56C},
		"..............",
		"..............",
		".......3......",
		"...3..32......",
		"...23.22..3...",
		"..1.2221.32...",
		".32.122122..3.",
		".122.12121.32.",
		"..122.212122..",
		"...12211221...",
		"....112111....",
		".....1111.....");
	private static final Stamp TUFT = new Stamp()
			.bar(4, 6, 2, 2, 0x72B571).bar(6, 8, 2, 1, 0x72B571)
			.bar(8, 5, 1, 3, 0x83C076).bar(4, 5, 2, 1, 0xD0EA9C);
	private static final Stamp LAWN = new Stamp()
			.bar(2, 4, 2, 1, 0x8CC679).bar(9, 9, 2, 1, 0xC9E99C);
	private static final Stamp RIPPLE = new Stamp()
			.bar(2, 6, 3, 1, 0x89D4EC).bar(5, 7, 4, 1, 0x89D4EC)
			.bar(9, 6, 3, 1, 0x89D4EC).bar(5, 8, 4, 1, 0x237CB2);
	private static final Stamp GLINT = new Stamp()
			.bar(2, 4, 4, 1, 0x69BCDF).bar(8, 9, 3, 1, 0x59ADD9)
			.bar(8, 10, 3, 1, 0x287FB7);
	private static final Stamp FALLS = new Stamp()
			.bar(0, 0, 3, 14, 0x49ABD5).bar(4, 1, 1, 9, 0xD5F5FD)
			.bar(7, 5, 2, 9, 0xAEF0F4).bar(10, 0, 2, 8, 0x55B7D9)
			.bar(12, 0, 1, 5, 0xD5F5FD).bar(1, 8, 1, 5, 0xA4EEFD);
	private static final Stamp SAND = new Stamp()
			.bar(3, 4, 2, 1, 0xDFA964).bar(8, 7, 2, 1, 0xFFE8AC)
			.bar(7, 8, 2, 1, 0xE2AB61).bar(4, 10, 1, 1, 0xE9B976);
	private static final Stamp GRAIN = new Stamp()
			.bar(9, 3, 2, 1, 0xE5B66D).bar(2, 9, 3, 1, 0xFFE1AA);
	private static final Stamp DUNE = new Stamp()
			.bar(1, 7, 4, 1, 0xB98C46).bar(5, 6, 3, 1, 0xB98C46)
			.bar(8, 5, 4, 1, 0xB98C46).bar(3, 9, 5, 1, 0xF4D387)
			.bar(8, 8, 3, 1, 0xF4D387).bar(4, 3, 1, 1, 0xBC8B58);
	private static final Stamp PLANKS = planks();
	private static final Stamp ROOF = roof();
	private static final Stamp WINDOW = new Stamp()
			.bar(2, 2, 10, 10, 0x95583B).bar(3, 3, 8, 8, 0x79BFD6)
			.bar(4, 4, 2, 2, 0xC5EEF3).bar(7, 4, 2, 1, 0xD7F6FB)
			.bar(3, 6, 8, 1, 0xAF6D4F).bar(6, 3, 1, 8, 0xAF6D4F)
			.bar(1, 11, 12, 1, 0xB6794E).bar(2, 12, 10, 1, 0xECCB9E);
	private static final Stamp CAVE = new Stamp()
			.bar(2, 7, 6, 3, 0x5B586B).bar(3, 5, 4, 4, 0x9695A5)
			.bar(4, 4, 2, 1, 0xC2BACB).bar(9, 9, 3, 2, 0x57576C)
			.bar(10, 8, 2, 2, 0xACA6B5);
	private static final Stamp ICE = new Stamp()
			.bar(3, 6, 1, 3, 0x8CCBE6).bar(4, 5, 2, 2, 0x8CCBE6)
			.bar(6, 3, 3, 2, 0x8CCBE6).bar(5, 9, 3, 2, 0xFFFFFF)
			.bar(8, 7, 2, 2, 0xFFFFFF).bar(10, 4, 1, 3, 0xFFFFFF);
	private static final Stamp BIKE = new Stamp()
			.bar(0, 6, 14, 4, 0x25283E).bar(0, 5, 14, 3, 0x9AA0AC)
			.bar(0, 5, 14, 1, 0xD7D1D7).bar(5, 4, 4, 5, 0xC7793E)
			.bar(5, 4, 4, 1, 0xFFE3A4).bar(6, 6, 2, 1, 0x613F42);
	private static final Stamp LEDGE = ledge();
	private static final Stamp LEDGE_E = LEDGE.turn(true);
	private static final Stamp LEDGE_W = LEDGE.turn(false);
	private static final Stamp STAIRS = stairs();
	private static final Stamp STAIRS_E = STAIRS.turn(false);
	private static final Stamp STAIRS_W = STAIRS.turn(true);

	private static Stamp planks() {
		Stamp s = new Stamp();
		for (int y = 0; y < SIDE; y += 7) {
			s.bar(0, y, 14, 1, 0xE6AE6D).bar(0, y + 5, 14, 1, 0xA36239)
				.bar(0, y + 6, 14, 1, 0x744530).bar(1, y + 3, 1, 1, 0x734532)
				.bar(12, y + 3, 1, 1, 0x734532).bar(y == 0 ? 4 : 6, y + 2, 4, 1, 0xCE9454);
		}
		return s;
	}

	private static Stamp roof() {
		Stamp s = new Stamp();
		for (int y = 0; y < SIDE; y += 7) {
			s.bar(0, y, 14, 1, 0xFDB47B).bar(0, y + 5, 14, 1, 0xCC6549)
				.bar(0, y + 6, 14, 1, 0xAF4D3D);
			for (int x = y == 0 ? 0 : 3; x < SIDE; x += 7) {
				s.bar(x, y, 1, 6, 0xC36545).bar(x + 1, y + 1, 1, 4, 0xEA926B);
			}
		}
		return s;
	}

	private static Stamp ledge() {
		Stamp s = new Stamp().bar(0, 11, 14, 2, 0x455238).bar(0, 1, 14, 1, 0x9BA456);
		for (int x = 0; x < 5; x++) {
			s.bar(2 + x, 3 + x, 2, 2, 0xF9F3B0).bar(10 - x, 3 + x, 2, 2, 0xF9F3B0);
		}
		return s;
	}

	private static Stamp stairs() {
		Stamp s = new Stamp();
		for (int step = 0; step < 3; step++) {
			int x = 2 - step;
			s.bar(x, 4 + step * 3, 14 - 2 * x, 1, 0xFEE1AA)
				.bar(x, 5 + step * 3, 14 - 2 * x, 2, 0x884D37);
		}
		return s.bar(6, 0, 2, 1, 0xFFF7DE).bar(5, 1, 4, 1, 0xFFF7DE).bar(4, 2, 6, 1, 0xFFF7DE);
	}

	private static Stamp symbol(int tile, int variant) {
		switch (tile) {
			case 0x21000001: return variant < 5 ? TREE : PINE;
			case 0x20000000: return variant == 0 ? TUFT : variant < 4 ? LAWN : null;
			case 0x0440001F:
			case 0x04400020: return GRASS;
			case 0x06001A3D: return variant < 3 ? RIPPLE : variant < 7 ? GLINT : null;
			case 0x23001A40: return FALLS;
			case 0x20800A02: return variant < 4 ? SAND : GRAIN;
			case 0x20A00A07: return DUNE;
			case 0x28000000: return PLANKS;
			case 0x01000ED4: return ROOF;
			case 0x04000000: return WINDOW;
			case 0x24000024: return CAVE;
			case 0x2400002D: return ICE;
			case 0x60000000: return BIKE;
			case 0x21000075: return LEDGE;
			case 0x21000272: return LEDGE_E;
			case 0x21000273: return LEDGE_W;
			case 0x2000006C: return STAIRS;
			case 0x2000006A: return STAIRS_E;
			case 0x20000069: return STAIRS_W;
			default: return null;
		}
	}

	public static void draw(Graphics g, int tileBytes, int x, int y, int size, int gridX, int gridY) {
		if (size < 8) {
			return;
		}
		int h = gridX * 0x9E3779B9 + gridY * 0xC2B2AE35;
		h = (h ^ (h >>> 16)) * 0x85EBCA6B;
		Stamp stamp = symbol(tileBytes, h >>> 29);
		if (stamp != null) {
			g.drawImage(stamp, x, y, size, size, null);
		}
	}

	public static Icon icon(int tileBytes, Color color, int size) {
		Stamp stamp = symbol(tileBytes, 0);
		return new Icon() {
			@Override public int getIconWidth() { return size; }
			@Override public int getIconHeight() { return size; }
			@Override public void paintIcon(Component c, Graphics g, int x, int y) {
				if (stamp != null && color != null && size > 0) {
					Color old = g.getColor();
					g.setColor(color);
					g.fillRect(x, y, size, size);
					g.drawImage(stamp, x, y, size, size, null);
					g.setColor(old);
				}
			}
		};
	}
}
