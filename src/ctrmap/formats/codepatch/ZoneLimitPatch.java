package ctrmap.formats.codepatch;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;
import ctrmap.util.LittleEndian;

/**
 * Auto-scaling code patch that lifts ORAS's hardcoded 536-zone limit so a
 * fan game can add new map zones.
 *
 * <p>Reverse-engineered from Omega Ruby's decompressed executable (code.bin;
 * virtual address = file offset + 0x00100000). Stock ORAS bakes the zone layout
 * into five constants: the ZoneData archive holds zones 0..535, then the master
 * header table at entry 536, then the "EN" encounter pack at entry 537. Five
 * places in code hardcode that layout:
 * <ol>
 *   <li>the boot master-table loader reads archive entry 536 (a {@code mov}),</li>
 *   <li>the master-table buffer size is 536 * 0x38 (a literal-pool word),</li>
 *   <li>the EN pack is read from entry 537 (a literal-pool word),</li>
 *   <li>+ (5) two zone-index bound checks reject index &gt;= 536 ({@code cmp}).</li>
 * </ol>
 * Appending a zone shifts the master/EN entries up, but the boot loader still
 * reads entry 536 (now a zone, wrong size) and panics -> black screen at boot.
 *
 * <p>This class raises all five to accommodate N new zones. The master-table
 * archive index and the two bounds are ARM <em>immediate</em> operands, and only
 * multiples of 4 are encodable in that range, so the master index is rounded up
 * to the next multiple of 4 (spare, never-visited zone slots absorb the
 * remainder). Every patch value is derived from that single number M:
 * <pre>
 *   M          = next multiple of 4 &gt;= (536 + N)     // master-table archive index
 *   masterSize = M * 0x38                             // buffer size
 *   enIndex    = M + 1                                // EN pack archive index
 *   bound      = M                                    // zone index must be &lt; M
 * </pre>
 *
 * <p>Pawn scripts also need the game's per-zone native library masks. The loader
 * at file offset 0x2d57a8 reads subfile 2 of the selected ZO and passes its
 * address, size and zone number to 0x2ff538. At 0x2ff5ac the game indexes
 * a separate array of 536 words by that number. The next word after the array
 * belongs to unrelated data. Changing only the five layout constants leaves
 * the new scripts with incorrect native bindings.
 *
 * <p>Every retail mask fits in 16 bits. Packing them into halfwords leaves room
 * for 1,072 slots in the original space, more than the zone index maximum of
 * 1,020. Both readers are changed together. The shared-script path still
 * indexes its own 32-bit table with a four-byte stride.
 *
 * <p>The patch targets the <b>decompressed</b> code (Luma3DS's {@code code.ips}
 * and Azahar both operate on the decompressed image), so offsets are file
 * offsets into code.bin.
 *
 * <p>BUILT AGAINST THE USER'S OWN EXECUTABLE, NEVER FROM N ALONE (F046). The IPS used to be
 * made from N and the five offsets, which were measured on Omega Ruby, without ever seeing the
 * code.bin it would be applied to - and handed to every ORAS user, an Alpha Sapphire one too,
 * whose executable is a different build at a path their game does not read. Both builders now
 * take the user's decompressed code.bin and {@link #verify} it first: every site must hold the
 * stock word Omega Ruby holds there, or nothing is produced and the refusal names the site.
 */
public class ZoneLimitPatch {

	/**
	 * Stock zone count this patch is measured from: the profile of the one game that supports adding
	 * zones answers it (F205, F207) - Omega Ruby / Alpha Sapphire, whose code.bin the patch is for.
	 */
	public static final int BASE_ZONES = ctrmap.gamedef.GameProfile.onlyGameWith(
			ctrmap.gamedef.GameProfile.Feature.ZONE_APPEND).retailZoneCount();
	/** Master-table row size in bytes: one zone header per row. */
	public static final int MASTER_ROW = ctrmap.formats.zone.ZoneHeader.SIZE;
	/** Omega Ruby title id (for the Luma patch path). */
	public static final String TITLE_ID = "000400000011C400";

	// Site = decompressed-code file offset + stock little-endian 32-bit word.
	// IMM sites are ARM mov/cmp whose imm8 encodes value/4 (rotate 15); patched
	// by replacing imm8 with M/4. WORD sites are literal-pool constants.
	private static final int OFF_MASTER_IDX  = 0x012bc0, W_MASTER_IDX  = 0xE3A01F86; // mov r1,#0x218
	private static final int OFF_BOUND_A     = 0x2d9774, W_BOUND_A     = 0xE3550F86; // cmp r5,#0x218
	private static final int OFF_BOUND_B     = 0x2d99f8, W_BOUND_B     = 0xE3560F86; // cmp r6,#0x218
	private static final int OFF_MASTER_SIZE = 0x012c0c, W_MASTER_SIZE = 0x00007540; // 536*0x38
	private static final int OFF_EN_IDX      = 0x00eae0, W_EN_IDX      = 0x00000219; // 537

	private static final int ZONE_MASKS = 0x487d58;
	private static final long STOCK_MASK_CRC = 0xecb600f0L;
	private static final int SHARED_MASKS = 0x487bd8;
	private static final int DEFAULT_MASK = 0x243; // 507 of 536 zones, including the empty script
	private static final int SCRIPT_TAG = 0x18;

	/** Largest N this class can encode (master index M keeps M/4 <= 0xFF). */
	public static final int MAX_NEW_ZONES = 0xFF * 4 - BASE_ZONES; // 484

	/** One 4-byte edit: where, the stock bytes, and the replacement bytes. */
	public static final class Patch {
		public final int fileOffset;
		public final byte[] original;
		public final byte[] patched;
		public final String desc;

		Patch(int off, int orig, int patched, String desc) {
			this.fileOffset = off;
			this.original = le(orig);
			this.patched = le(patched);
			this.desc = desc;
		}
	}

	/** The master-table archive index for N added zones: next multiple of 4 &gt;= 536+N. */
	public static int masterIndex(int newZones) {
		if (newZones < 1) {
			throw new IllegalArgumentException("newZones must be >= 1");
		}
		if (newZones > MAX_NEW_ZONES) {
			throw new IllegalArgumentException("at most " + MAX_NEW_ZONES + " new zones supported");
		}
		return (BASE_ZONES + newZones + 3) & ~3;
	}

	/**
	 * The master-table archive index once {@code addZones} more are added to a game that holds
	 * {@code currentZones} now - the zones a previous append made, spares included, count toward
	 * N, because the patch is always measured from the stock base.
	 *
	 * <p>ADDING IS NOT ONE-SHOT (F039). The appender refused any game that was not exactly the
	 * stock 536, so the only way to a fifth zone after four was "Remove added zones", which
	 * deletes every added zone and what was built in them. The code patch was never the obstacle:
	 * it is built from the stock executable for any N, so a second append is the same patch for
	 * a larger N, installed over the first.
	 *
	 * @throws IllegalArgumentException for a game with fewer than the stock zones, or a total
	 *         past {@link #MAX_NEW_ZONES}
	 */
	public static int masterIndexFrom(int currentZones, int addZones) {
		if (currentZones < BASE_ZONES) {
			throw new IllegalArgumentException("the game holds " + currentZones + " zones, fewer than the stock "
					+ BASE_ZONES + " this patch is measured from");
		}
		return masterIndex(currentZones - BASE_ZONES + addZones);
	}

	/** Spare (never-visited) zone slots created to keep the master index a multiple of 4. */
	@ctrmap.util.ForSuites("SEAM: ZoneLimitPatchTest asks the padding an append of N makes on a stock game; the append counts its own from the game as it is, which a previous append may have grown")
	public static int spareZones(int newZones) {
		return masterIndex(newZones) - (BASE_ZONES + newZones);
	}

	public static List<Patch> patches(int newZones) {
		int m = masterIndex(newZones);
		int imm8 = m / 4; // ARM immediate: (m/4) rotated right 30 == (m/4) << 2 == m
		List<Patch> out = new ArrayList<>();
		out.add(new Patch(OFF_MASTER_IDX, W_MASTER_IDX, (W_MASTER_IDX & ~0xFF) | imm8, "master-table archive index = " + m));
		out.add(new Patch(OFF_BOUND_A, W_BOUND_A, (W_BOUND_A & ~0xFF) | imm8, "zone-index bound A = " + m));
		out.add(new Patch(OFF_BOUND_B, W_BOUND_B, (W_BOUND_B & ~0xFF) | imm8, "zone-index bound B = " + m));
		out.add(new Patch(OFF_MASTER_SIZE, W_MASTER_SIZE, m * MASTER_ROW, "master-table size = " + (m * MASTER_ROW)));
		out.add(new Patch(OFF_EN_IDX, W_EN_IDX, m + 1, "EN-pack archive index = " + (m + 1)));

		// Reuse r1 for the script address/size pair at state+60 through the
		// existing ldm at 0x2ff5b4. This frees one instruction to scale r4
		// (zone ID) in r12 for ldrh, which has no shifted register operand.
		out.add(new Patch(0x2ff594, 0xe286003c, 0xe286103c, "Pawn add r1,r6,#60"));
		out.add(new Patch(0x2ff59c, 0xe8800120, 0xe8810120, "Pawn stm r1,{r5,r8}"));
		out.add(new Patch(0x2ff5a0, 0xe286103c, 0xe084c004, "Pawn add r12,r4,r4"));
		out.add(new Patch(0x2ff5ac, 0xe7900104, 0xe19000bc, "Pawn ldrh r0,[r0,r12]"));
		// The dispatcher reaches the same load via two local-script paths.
		// Its addne for shared scripts (0x2fb2e8) retains the stock stride.
		out.add(new Patch(0x2fb2dc, 0x008a0108, 0x008a0088, "Pawn addeq r0,r10,r8,lsl #1"));
		out.add(new Patch(0x2fb378, 0xe08a0100, 0xe08a0080, "Pawn add r0,r10,r0,lsl #1"));
		out.add(new Patch(0x2fb2ec, 0xe5900000, 0xe1d000b0, "Pawn ldrh r0,[r0]"));
		return out;
	}

	/** The build the offsets were measured on, which a code.bin must be before it is patched. */
	public static final String MEASURED_ON = "Omega Ruby (title " + TITLE_ID + ")";

	/**
	 * Checks a decompressed code.bin holds the stock word at every site this patch edits.
	 *
	 * @throws IllegalStateException naming the first site that differs, or a file too short to
	 *         hold one: it is not the build these offsets were measured on, and nothing may be
	 *         patched - Alpha Sapphire's executable is a different build whose offsets nobody has
	 *         measured
	 */
	public static void verify(byte[] code) {
		for (Patch p : patches(1)) {
			verifyWord(code, p.fileOffset, LittleEndian.i32(p.original, 0), p.desc);
		}
		verifyWord(code, 0x2ff6ec, 0x100000 + ZONE_MASKS, "Pawn loader table");
		verifyWord(code, 0x2fb380, 0x100000 + ZONE_MASKS, "Pawn dispatcher table");
		verifyWord(code, 0x2fb390, 0x100000 + SHARED_MASKS, "shared Pawn table");
		verifyWord(code, 0x2fb2e8, 0x10810100, "shared Pawn word stride");
		verifyWord(code, 0x2ff5b4, 0xe8910006, "Pawn script address and size");
		// The halfword load is common to both tables. Check both against
		// the measured build, including the upper halves it will discard.
		verifyTable(code, SHARED_MASKS, ZONE_MASKS - SHARED_MASKS, 0x7ed45945L);
		verifyTable(code, ZONE_MASKS, 4 * BASE_ZONES, STOCK_MASK_CRC);
	}

	private static void verifyWord(byte[] code, int at, int expected, String desc) {
		if (code == null || code.length < at + 4) {
			throw new IllegalStateException(String.format("this file is %d bytes, too short to hold"
					+ " the patch site at 0x%X (%s) - it is not a decompressed code.bin of %s.",
					code == null ? 0 : code.length, at, desc, MEASURED_ON));
		}
		int actual = LittleEndian.i32(code, at);
		if (actual != expected) {
			throw new IllegalStateException(String.format("this code.bin is not the %s build"
					+ " the zone-limit patch was measured on: offset 0x%X (%s) holds %08X where"
					+ " that build holds %08X. An Alpha Sapphire executable is a different build"
					+ " whose offsets nobody has measured, so nothing was patched.",
					MEASURED_ON, at, desc, actual, expected));
		}
	}

	private static void verifyTable(byte[] code, int at, int length, long expected) {
		if (code.length < at + length) {
			throw new IllegalStateException(String.format("This code.bin is too short to hold the Pawn native"
					+ " table at 0x%X in %s.", at, MEASURED_ON));
		}
		CRC32 checksum = new CRC32();
		checksum.update(code, at, length);
		if (checksum.getValue() != expected) {
			throw new IllegalStateException(String.format("The Pawn native table at 0x%X differs from the"
					+ " measured %s build. Choose an original decompressed code.bin.", at, MEASURED_ON));
		}
	}

	/** Include the largest packed table so replacing or removing a larger patch leaves no stale records. */
	public static int[][] owned() {
		List<Patch> sites = patches(1);
		int[][] out = new int[sites.size() + 1][];
		for (int i = 0; i < sites.size(); i++) {
			out[i] = new int[]{sites.get(i).fileOffset, sites.get(i).fileOffset + 4};
		}
		out[sites.size()] = new int[]{ZONE_MASKS, ZONE_MASKS + 2 * (BASE_ZONES + MAX_NEW_ZONES)};
		return out;
	}

	/**
	 * The loader discards the value returned by the header +0x18 getter
	 * at 0x2d5750. It does retain the zone ID, so each new zone needs a
	 * mask of its own. The editor copies the tag when cloning a map and
	 * all 536 original tags are distinct. Match a clone back to its source
	 * by tag when available. This also works for a clone of a clone.
	 */
	private static byte[] nativeMasks(int count, byte[] code, int table, byte[] master) {
		if (master != null && master.length != count * MASTER_ROW) {
			throw new IllegalStateException("Expected a master table with " + count + " zone headers.");
		}
		Map<Integer, Integer> byTag = new HashMap<>();
		byte[] packed = new byte[2 * count];
		for (int zone = 0; zone < count; zone++) {
			int tag = master == null ? -1 : LittleEndian.u16(master, zone * MASTER_ROW + SCRIPT_TAG);
			int mask;
			if (zone < BASE_ZONES) {
				mask = LittleEndian.i32(code, table + 4 * zone);
				if (master != null) {
					// A project may already have cloned a stock zone into another.
					// A conflicting tag cannot uniquely identify a special library.
					byTag.merge(tag, mask, (a, b) -> a.equals(b) ? a : DEFAULT_MASK);
				}
			} else {
				mask = byTag.getOrDefault(tag, DEFAULT_MASK);
			}
			LittleEndian.putU16(packed, 2 * zone, mask);
		}
		return packed;
	}

	/**
	 * Builds an IPS patch (for Luma3DS: sdmc:/luma/titles/{@value #TITLE_ID}/code.ips) for THIS
	 * code.bin, after {@link #verify} has passed on it.
	 *
	 * @throws IllegalStateException when it is not the build the offsets fit - nothing is built
	 */
	public static byte[] buildIPS(int newZones, byte[] code) {
		return buildIPS(newZones, code, null);
	}

	/** Supply the grown master table to inherit specialized native libraries from each map template. */
	public static byte[] buildIPS(int newZones, byte[] code, byte[] master) {
		verify(code);
		List<int[]> records = new ArrayList<>();
		for (Patch p : patches(newZones)) {
			records.add(Ips.record(p.fileOffset, p.patched, 0, 4));
		}
		byte[] masks = nativeMasks(masterIndex(newZones), code, ZONE_MASKS, master);
		records.add(Ips.record(ZONE_MASKS, masks, 0, masks.length));
		return Ips.write(records);
	}

	/**
	 * The patch for a game whose ZoneData holds {@code zoneCount} zone slots now - what Add zones saved, made
	 * again for a game that already has them (census H.2). Add zones was the only producer and runs once per
	 * stock base, so a patch lost to a cancelled save or a failed write could never be made again, and the game
	 * black-screened without it.
	 *
	 * @throws IllegalStateException when the game has no added zones, holds a count no append leaves, or
	 * {@code code} is not the executable this patch is measured on
	 */
	public static byte[] forZoneCount(int zoneCount, byte[] code) {
		return forZoneCount(zoneCount, code, null);
	}

	/** Regenerate the same script bindings from a previously saved master table. */
	public static byte[] forZoneCount(int zoneCount, byte[] code, byte[] master) {
		return buildIPS(addedSlots(zoneCount), code, master);
	}

	private static int addedSlots(int zoneCount) {
		if (zoneCount <= BASE_ZONES) {
			throw new IllegalStateException("This game holds " + zoneCount + " zones, the stock " + BASE_ZONES
					+ " or fewer: it has no added zones, so it needs no zone-limit patch.");
		}
		int newZones = zoneCount - BASE_ZONES;
		if (newZones > MAX_NEW_ZONES || masterIndex(newZones) != zoneCount) {
			throw new IllegalStateException("This game holds " + zoneCount + " zone slots, which no append leaves"
					+ " (a multiple of 4, at most " + (BASE_ZONES + MAX_NEW_ZONES) + "), so no zone-limit patch is made"
					+ " for it.");
		}
		return newZones;
	}

	/** Check a standalone or merged deployment patch for a game with added zones. */
	public static void verifyIPS(int zoneCount, byte[] ips) {
		verifyIPS(zoneCount, ips, null);
	}

	/**
	 * Check the effective writes, even if a shop or icon save has split or
	 * merged records. Require all layout words, both Pawn readers, the exact
	 * stock bindings, and one valid mask per new slot. With the packed game's
	 * master table, also check the template bindings of every new zone.
	 */
	public static void verifyIPS(int zoneCount, byte[] ips, byte[] master) {
		int added = addedSlots(zoneCount);
		if (ips == null || !Ips.isIps(ips)) {
			throw stale("A valid code.ips is missing.");
		}
		List<int[]> records;
		try {
			records = Ips.parse(ips);
		} catch (IllegalArgumentException | IndexOutOfBoundsException malformed) {
			throw stale("The code.ips records are incomplete or unsupported.");
		}
		if (!Arrays.equals(ips, Ips.write(records))) {
			throw stale("The code.ips records have an invalid ending.");
		}
		for (Patch p : patches(added)) {
			if (!Arrays.equals(p.patched, patchedBytes(records, p.fileOffset, 4))) {
				throw stale("This code.ips does not match the " + zoneCount + " map slots or their script loader.");
			}
		}
		byte[] masks = patchedBytes(records, ZONE_MASKS, zoneCount * 2);
		byte[] stock = new byte[BASE_ZONES * 4];
		Set<Integer> known = new HashSet<>();
		for (int i = 0; i < BASE_ZONES; i++) {
			int mask = LittleEndian.u16(masks, 2 * i);
			known.add(mask);
			LittleEndian.putI32(stock, 4 * i, mask);
		}
		CRC32 crc = new CRC32();
		crc.update(stock);
		if (crc.getValue() != STOCK_MASK_CRC) {
			throw stale("The original maps have incorrect script bindings in code.ips.");
		}
		for (int i = BASE_ZONES; i < zoneCount; i++) {
			if (!known.contains(LittleEndian.u16(masks, 2 * i))) {
				throw stale("Map " + i + " has unknown script bindings in code.ips.");
			}
		}
		if (master != null && !Arrays.equals(masks, nativeMasks(zoneCount, stock, 0, master))) {
			throw stale("The script bindings in code.ips no longer match this project's map templates.");
		}
	}

	/** Later records override earlier writes. Missing bytes are distinct from explicit zeroes. */
	private static byte[] patchedBytes(List<int[]> records, int at, int length) {
		byte[] out = new byte[length];
		boolean[] present = new boolean[length];
		for (int[] record : records) {
			int end = Math.min(at + length, record[0] + record[1]);
			for (int i = Math.max(at, record[0]); i < end; ++i) {
				out[i - at] = (byte) record[2 + i - record[0]];
				present[i - at] = true;
			}
		}
		for (boolean written : present) {
			if (!written) {
				throw stale("The map limits or script bindings are missing from code.ips.");
			}
		}
		return out;
	}

	private static IllegalStateException stale(String reason) {
		return new IllegalStateException(reason + " Run Make zone-limit patch for the current game before deploying.");
	}

	/**
	 * Returns a patched copy of a decompressed code.bin, verifying every stock
	 * word first (throws if the input is not a matching ORAS build).
	 */
	@ctrmap.util.ForSuites("ORACLE: patches a code.bin word by word with every stock word verified, so a suite can hold the IPS the editor deploys, applied, to it")
	public static byte[] applyToCode(int newZones, byte[] code) {
		verify(code);
		byte[] out = code.clone();
		for (Patch p : patches(newZones)) {
			System.arraycopy(p.patched, 0, out, p.fileOffset, 4);
		}
		byte[] masks = nativeMasks(masterIndex(newZones), code, ZONE_MASKS, null);
		System.arraycopy(masks, 0, out, ZONE_MASKS, masks.length);
		return out;
	}

	private static byte[] le(int v) {
		byte[] b = new byte[4];
		LittleEndian.putI32(b, 0, v);
		return b;
	}
}
