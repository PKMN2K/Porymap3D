package ctrmap.tests;

import ctrmap.formats.codepatch.ZoneLimitPatch;
import ctrmap.formats.codepatch.ZoneLimitPatch.Patch;
import ctrmap.formats.codepatch.Ips;
import ctrmap.util.LittleEndian;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

/**
 * Validates the auto-scaling zone-limit patch: the master-index math, the
 * generated patch values/IPS, and - if a decompressed ORAS code.bin is present -
 * that every reverse-engineered stock word matches the real executable and the
 * patched bytes are exactly what we expect.
 *
 * Run: java -cp "build/classes;..." ctrmap.tests.ZoneLimitPatchTest [code.bin]
 */
public class ZoneLimitPatchTest {

	private static final String DEFAULT_CODE = "../code.bin";
	private static final int ZONE_MASKS = 0x487d58, SHARED_MASKS = 0x487bd8;
	private static int fails = 0;

	public static void main(String[] args) throws Exception {
		// 1. master-index rounding (next multiple of 4 >= 536+N)
		checkEq(540, ZoneLimitPatch.masterIndex(1), "N=1 -> 540");
		checkEq(540, ZoneLimitPatch.masterIndex(2), "N=2 -> 540");
		checkEq(540, ZoneLimitPatch.masterIndex(4), "N=4 -> 540");
		checkEq(544, ZoneLimitPatch.masterIndex(5), "N=5 -> 544");
		checkEq(544, ZoneLimitPatch.masterIndex(8), "N=8 -> 544");
		checkEq(548, ZoneLimitPatch.masterIndex(9), "N=9 -> 548");
		checkEq(3, ZoneLimitPatch.spareZones(1), "N=1 spares=3");
		checkEq(0, ZoneLimitPatch.spareZones(4), "N=4 spares=0");
		checkEq(0, ZoneLimitPatch.spareZones(8), "N=8 spares=0");

		// 1b. growing a game a previous append grew (F039): counted from the stock base, the
		// previous append's spares included, so a second append is the same patch for a larger N
		checkEq(540, ZoneLimitPatch.masterIndexFrom(536, 1), "from stock, +1 -> 540");
		checkEq(544, ZoneLimitPatch.masterIndexFrom(540, 1), "from 540 (an append before), +1 -> 544");
		checkEq(544, ZoneLimitPatch.masterIndexFrom(540, 4), "from 540, +4 -> 544");
		checkEq(552, ZoneLimitPatch.masterIndexFrom(544, 5), "from 544, +5 -> 552");
		int grown = ZoneLimitPatch.masterIndexFrom(540, 1);
		checkEq(grown, ZoneLimitPatch.masterIndex(grown - ZoneLimitPatch.BASE_ZONES),
				"the patch for N = M - 536 names that same master index");
		String fewer = null;
		try {
			ZoneLimitPatch.masterIndexFrom(535, 1);
		} catch (IllegalArgumentException refused) {
			fewer = refused.getMessage();
		}
		check(fewer != null && fewer.contains("fewer than the stock"),
				"a game with fewer than the stock zones is refused, in words: " + fewer);
		String past = null;
		try {
			ZoneLimitPatch.masterIndexFrom(ZoneLimitPatch.BASE_ZONES + ZoneLimitPatch.MAX_NEW_ZONES - 4, 5);
		} catch (IllegalArgumentException refused) {
			past = refused.getMessage();
		}
		check(past != null && past.contains("at most"), "and a total past the limit is refused: " + past);

		// 2. patch values for N=1 (M=540): master idx 540, size 540*0x38=0x7620, EN 541, bound 540
		List<Patch> p = ZoneLimitPatch.patches(1);
		checkEq(12, p.size(), "5 layout words and 7 Pawn instructions");
		checkBytes(p.get(0), 0x012bc0, new byte[]{(byte) 0x87, 0x1F, (byte) 0xA0, (byte) 0xE3}, "master idx -> mov r1,#0x21C(540)");
		checkBytes(p.get(1), 0x2d9774, new byte[]{(byte) 0x87, 0x0F, 0x55, (byte) 0xE3}, "bound A -> cmp r5,#0x21C");
		checkBytes(p.get(2), 0x2d99f8, new byte[]{(byte) 0x87, 0x0F, 0x56, (byte) 0xE3}, "bound B -> cmp r6,#0x21C");
		checkBytes(p.get(3), 0x012c0c, new byte[]{0x20, 0x76, 0x00, 0x00}, "master size -> 0x7620 (540*0x38)");
		checkBytes(p.get(4), 0x00eae0, new byte[]{0x1D, 0x02, 0x00, 0x00}, "EN idx -> 541");

		// 3. IPS well-formed: layout, Pawn instructions and packed native table, built against an executable holding
		// the stock words, which is the only kind it may be built against now (F046)
		byte[] stock = withStockSites(new byte[0]);
		byte[] ips = ZoneLimitPatch.buildIPS(1, stock);
		check("PATCH".equals(new String(ips, 0, 5, "ASCII")), "IPS starts with PATCH");
		check("EOF".equals(new String(ips, ips.length - 3, 3, "ASCII")), "IPS ends with EOF");
		checkEq(5 + 12 * 9 + 5 + 540 * 2 + 3, ips.length, "IPS includes one halfword per zone");
		checkScriptBindings(stock);
		checkDeployment(stock, ips);

		// 3b. any other build is refused, naming the site - never patched blind (F046). One site
		// differing is what another build's executable looks like from here.
		final byte[] other = stock.clone();
		other[0x2d9774] ^= 0x01;
		String refused = refusal(() -> ZoneLimitPatch.buildIPS(1, other));
		check(refused != null && refused.contains("0x2D9774") && refused.contains("Alpha Sapphire"),
				"a code.bin that differs at one site is refused, naming the site and the edition: " + refused);
		check(refusal(() -> ZoneLimitPatch.applyToCode(1, other)) != null, "and applyToCode refuses it too");
		String tooShort = refusal(() -> ZoneLimitPatch.buildIPS(1, new byte[0x1000]));
		check(tooShort != null && tooShort.contains("too short"),
				"a file too short to hold the sites is refused, not read past its end: " + tooShort);

		// 3c. the dialog that hands the patch out verifies the user's executable BEFORE it stages
		// a single zone, and builds the patch from that same file
		File panel = new File("src/ctrmap/humaninterface/ZoneLoadingPanel.java");
		if (!panel.isFile()) {
			fail("the zone dialog's source is there to read: " + panel.getAbsolutePath());
		} else {
			String body = SourceSeamTest.stripComments(new String(Files.readAllBytes(panel.toPath()),
					java.nio.charset.StandardCharsets.UTF_8));
			int verified = body.indexOf("ZoneLimitPatch.verify(code)");
			int appended = body.indexOf("ZoneAppender.appendZones(realZones");
			int built = body.indexOf("ZoneLimitPatch.buildIPS(res.patchZones, code");
			check(verified >= 0 && appended > verified && built > appended,
					"the dialog verifies code.bin, then appends, then builds the patch from it ("
					+ verified + ", " + appended + ", " + built + ")");
			//census M.46: the title the patch installs under is ZoneLimitPatch's one constant, never a copy of it
			check(!body.contains(ZoneLimitPatch.TITLE_ID) && body.contains("ZoneLimitPatch.TITLE_ID"),
					"the Add zones instruction names the patch's title through ZoneLimitPatch.TITLE_ID, not a copy");
			int saidWhere = body.split("MAKE_IT_AGAIN", -1).length - 1;
			check(saidWhere >= 3 && !body.contains("regenerate it before testing"),
					"an append whose patch was not saved says where to make it again, both ways it can happen ("
					+ saidWhere + " mentions)");
		}

		// 3d. MADE AGAIN for a game that already has its zones (census H.2): Add zones was the only producer and
		// runs once per stock base, so a patch lost to a cancelled save or a failed write could never be made again
		int slots = ZoneLimitPatch.masterIndex(1);
		check(Arrays.equals(ZoneLimitPatch.forZoneCount(slots, stock),
				ZoneLimitPatch.buildIPS(slots - ZoneLimitPatch.BASE_ZONES, stock)),
				"the patch made again for a game holding " + slots + " slots is the one Add zones saved for it");
		String none = refusal(() -> ZoneLimitPatch.forZoneCount(ZoneLimitPatch.BASE_ZONES, stock));
		check(none != null && none.contains("no added zones"), "a stock game is refused, saying it needs none: " + none);
		String odd = refusal(() -> ZoneLimitPatch.forZoneCount(ZoneLimitPatch.BASE_ZONES + 1, stock));
		check(odd != null && odd.contains("no append leaves"), "a count no append leaves is refused: " + odd);
		File frame = new File("src/ctrmap/CtrmapMainframe.java");
		String deploy = frame.isFile() ? CollisionReadTest.body(SourceSeamTest.stripComments(new String(
				Files.readAllBytes(frame.toPath()), java.nio.charset.StandardCharsets.UTF_8)), "private void deployModAction()") : null;
		check(deploy != null && deploy.contains("mZonePnl.makeZoneLimitPatch()"),
				"and the deploy dialog, which asks for the patch, makes it for the zones the game holds");

		// 3e. SAVED WHERE THE USER PICKS, AND NOWHERE ON A CANCEL (the 2026-10-15 shared sweep, ZoneLoadingPanel 1543,
		// negate-if, SURVIVED: no suite answered the save's chooser). Inverted, a file picked saved nothing and a cancel
		// wrote code.ips into whatever folder the program runs in. The save is asked of a panel made without its
		// constructor - it reads nothing of the panel but the parent it hands the chooser - with a patch of no records.
		aZoneLimitPatchIsSavedWhereThePickedAndNowhereOnCancel();
		aZoneLimitPatchIsMadeOnlyWithAWorkspace();

		// 4. against the real code.bin: stock words must all match (verifier throws otherwise)
		File codeFile = new File(args.length > 0 ? args[0] : DEFAULT_CODE);
		if (codeFile.exists()) {
			byte[] code = Files.readAllBytes(codeFile.toPath());
			try {
				byte[] patched = ZoneLimitPatch.applyToCode(1, code);
				checkScriptBindings(code);
				// spot-check the patched words landed correctly
				checkEq(0x87, patched[0x012bc0] & 0xFF, "patched master-idx low byte = 0x87");
				checkEq(0x76, patched[0x012c0d] & 0xFF, "patched master-size high byte = 0x76");
				checkEq(0x1D, patched[0x00eae0] & 0xFF, "patched EN-idx low byte = 0x1D");
				// Every changed byte lies inside a word or the active part of the native table.
				int diff = 0;
				for (int i = 0; i < code.length; i++) {
					if (code[i] != patched[i]) {
						diff++;
						boolean inWindow = i >= ZONE_MASKS && i < ZONE_MASKS + 2 * 540;
						for (Patch pp : p) {
							if (i >= pp.fileOffset && i < pp.fileOffset + 4) {
								inWindow = true;
								break;
							}
						}
						check(inWindow, "changed byte 0x" + Integer.toHexString(i) + " is inside a patch window");
					}
				}
				checkEq(588, diff, "N=1 on the measured build changes exactly 588 bytes");
			} catch (IllegalStateException ex) {
				fails++;
				System.out.println("FAILURE: real code.bin stock-word mismatch: " + ex.getMessage());
			}
		} else {
			Skip.section("code.bin not found - the real-binary verification did not run");
		}

		System.out.println();
		if (fails == 0) {
			System.out.println("PASS");
		} else {
			System.out.println("FAIL (" + fails + ")");
			System.exit(1);
		}
	}

	/** A synthetic checksum-matching pair of native tables and the two dispatch sites. */
	static byte[] withStockSites(byte[] base) {
		byte[] code = Arrays.copyOf(base, Math.max(base.length, ZONE_MASKS + 536 * 4));
		for (Patch p : ZoneLimitPatch.patches(1)) {
			System.arraycopy(p.original, 0, code, p.fileOffset, 4);
		}
		LittleEndian.putI32(code, 0x2ff6ec, 0x587d58);
		LittleEndian.putI32(code, 0x2fb380, 0x587d58);
		LittleEndian.putI32(code, 0x2fb390, 0x587bd8);
		LittleEndian.putI32(code, 0x2fb2e8, 0x10810100);
		LittleEndian.putI32(code, 0x2ff5b4, 0xe8910006);
		for (int i = SHARED_MASKS; i < ZONE_MASKS + 536 * 4; i += 4) {
			LittleEndian.putI32(code, i, 0x243);
		}
		setMasks(code, SHARED_MASKS, 0x247, 0);
		setMasks(code, SHARED_MASKS, 0x24f, 84);
		setMasks(code, SHARED_MASKS, 0x253, 63);
		setMasks(code, SHARED_MASKS, 0x643, 15, 38, 46, 71, 73, 74, 75, 77, 81);
		setMasks(code, SHARED_MASKS, 0x6c3, 72);
		setMasks(code, ZONE_MASKS, 0x2c3, 24, 28, 30, 31, 41, 53, 65, 66, 67, 68, 359, 360, 361,
				363, 365, 428, 429, 440, 443);
		setMasks(code, ZONE_MASKS, 0x343, 448, 517, 520);
		setMasks(code, ZONE_MASKS, 0x643, 34, 308, 354, 355, 356, 357, 358);
		return code;
	}

	private static void setMasks(byte[] code, int at, int mask, int... ids) {
		for (int id : ids) {
			LittleEndian.putI32(code, at + 4 * id, mask);
		}
	}

	private static void checkScriptBindings(byte[] code) {
		byte[] original = code.clone();
		byte[] patched = Ips.apply(code, ZoneLimitPatch.buildIPS(1, code));
		check(Arrays.equals(patched, ZoneLimitPatch.applyToCode(1, code)), "IPS and direct patch agree");
		checkEq(0xe286103c, LittleEndian.i32(patched, 0x2ff594), "address/size at r1 = state + 60");
		checkEq(0xe8810120, LittleEndian.i32(patched, 0x2ff59c), "store pair through r1");
		checkEq(0xe084c004, LittleEndian.i32(patched, 0x2ff5a0), "scale zone into r12");
		checkEq(0xe19000bc, LittleEndian.i32(patched, 0x2ff5ac), "read halfword from r0+r12");
		checkEq(0x008a0088, LittleEndian.i32(patched, 0x2fb2dc), "local event uses halfword stride");
		checkEq(0xe08a0080, LittleEndian.i32(patched, 0x2fb378), "local fallback uses halfword stride");
		checkEq(0xe1d000b0, LittleEndian.i32(patched, 0x2fb2ec), "common dispatch reads a halfword");
		checkEq(0x10810100, LittleEndian.i32(patched, 0x2fb2e8), "shared event keeps full word stride");
		for (int i = 0; i < 96; i++) {
			checkEq(LittleEndian.i32(code, SHARED_MASKS + 4 * i), LittleEndian.u16(patched, SHARED_MASKS + 4 * i),
					"shared script preserves libraries " + i);
		}
		for (int i = 0; i < 540; i++) {
			checkEq(i < 536 ? LittleEndian.i32(code, ZONE_MASKS + 4 * i) : 0x243,
					LittleEndian.u16(patched, ZONE_MASKS + 2 * i), "zone preserves libraries " + i);
		}
		byte[] master = new byte[1020 * 56];
		for (int i = 0; i < 1020; i++) {
			// Reverse the original tags so confusing an ID with a tag fails.
			LittleEndian.putU16(master, i * 56 + 0x18, 700 - i % 536);
		}
		LittleEndian.putU16(master, 1019 * 56 + 0x18, 65535);
		byte[] grown = ZoneLimitPatch.buildIPS(484, code, master);
		check(Arrays.equals(grown, ZoneLimitPatch.forZoneCount(1020, code, master)), "rebuild retains donor bindings");
		ZoneLimitPatch.verifyIPS(1020, grown);
		ZoneLimitPatch.verifyIPS(1020, grown, master);
		LittleEndian.putU16(master, 1019 * 56 + 0x18, 700 - 24);
		check(refusal(() -> ZoneLimitPatch.verifyIPS(1020, grown, master)) != null, "changed template requires new patch");
		byte[] largest = Ips.apply(code, grown);
		for (int i = 0; i < 1020; i++) {
			int expected = i == 1019 ? 0x243 : LittleEndian.i32(code, ZONE_MASKS + 4 * (i % 536));
			checkEq(expected, LittleEndian.u16(largest, ZONE_MASKS + 2 * i), "template libraries for " + i);
		}
		checkEq(LittleEndian.i32(code, ZONE_MASKS + 2040), LittleEndian.i32(largest, ZONE_MASKS + 2040),
				"maximum count stays inside allocated native table");
		check(refusal(() -> ZoneLimitPatch.forZoneCount(540, code, master)) != null, "wrong master length refused");
		for (int at : new int[]{0x2ff5ac, 0x2fb378, 0x2fb380, 0x2fb2e8, SHARED_MASKS + 2, ZONE_MASKS + 535 * 4}) {
			patched = code.clone();
			patched[at] ^= 1;
			final byte[] changed = patched;
			String refused = refusal(() -> ZoneLimitPatch.buildIPS(1, changed));
			check(refused != null && refused.contains("Pawn"), "mismatched Pawn dependency refused at " + at);
		}
		check(Arrays.equals(code, original), "patch builders never mutate their input code");
	}

	private static void checkDeployment(byte[] code, byte[] ips) {
		ZoneLimitPatch.verifyIPS(540, ips);
		byte[] other = Ips.write(Arrays.asList(new int[]{0x1234, 2, 7, 8}));
		ZoneLimitPatch.verifyIPS(540, Ips.merge(other, ips));
		check(refusal(() -> ZoneLimitPatch.verifyIPS(544, ips)) != null, "stale count blocked");
		check(refusal(() -> ZoneLimitPatch.verifyIPS(540, null)) != null, "missing patch blocked");
		List<int[]> records = Ips.parse(ips);
		byte[] legacy = Ips.write(records.subList(0, 5));
		check(refusal(() -> ZoneLimitPatch.verifyIPS(540, legacy)) != null, "old layout-only patch blocked");
		byte[] partial = Ips.write(records.subList(0, records.size() - 1));
		check(refusal(() -> ZoneLimitPatch.verifyIPS(540, partial)) != null, "missing mask table blocked");
		int[] masks = records.get(records.size() - 1);
		masks[1]--;
		check(refusal(() -> ZoneLimitPatch.verifyIPS(540, Ips.write(records))) != null, "one missing byte blocked");
		masks[1]++;
		for (int at : new int[]{0, 535, 536, 539}) {
			masks[2 + at * 2] ^= 0x20;
			check(refusal(() -> ZoneLimitPatch.verifyIPS(540, Ips.write(records))) != null, "bad mask blocked " + at);
			masks[2 + at * 2] ^= 0x20;
		}
		records.add(Ips.record(0x2ff5ac, code, 0x2ff5ac, 4));
		check(refusal(() -> ZoneLimitPatch.verifyIPS(540, Ips.write(records))) != null, "late override of loader blocked");
		byte[] malformed = ips.clone();
		malformed[8] = (byte) 0xff;
		String refused = refusal(() -> ZoneLimitPatch.verifyIPS(540, malformed));
		check(refused != null && refused.contains("Make zone-limit patch"), "invalid IPS prompts regeneration");
	}

	private interface Act {
		void run();
	}

	/** The refusal an act threw, or null when it did not refuse; any other exception is named. */
	private static String refusal(Act act) {
		try {
			act.run();
			return null;
		} catch (IllegalStateException refused) {
			return refused.getMessage();
		} catch (RuntimeException threw) {
			return "threw instead of refusing: " + threw;
		}
	}

	private static void checkBytes(Patch p, int expOff, byte[] expBytes, String what) {
		if (p.fileOffset != expOff) {
			fail(what + " (offset 0x" + Integer.toHexString(p.fileOffset) + " != 0x" + Integer.toHexString(expOff) + ")");
			return;
		}
		for (int i = 0; i < 4; i++) {
			if (p.patched[i] != expBytes[i]) {
				fail(what + " (byte " + i + " = " + (p.patched[i] & 0xFF) + " != " + (expBytes[i] & 0xFF) + ")");
				return;
			}
		}
	}

	/** See section 3e of {@link #main}. */
	static void aZoneLimitPatchIsSavedWhereThePickedAndNowhereOnCancel() throws Exception {
		java.lang.reflect.Field theUnsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
		theUnsafe.setAccessible(true);
		Object unsafe = theUnsafe.get(null);
		Object panel = unsafe.getClass().getMethod("allocateInstance", Class.class).invoke(unsafe,
				ctrmap.humaninterface.ZoneLoadingPanel.class);
		java.lang.reflect.Method save = ctrmap.humaninterface.ZoneLoadingPanel.class.getDeclaredMethod("saveZoneLimitIps",
				byte[].class);
		save.setAccessible(true);
		byte[] none = ctrmap.formats.codepatch.Ips.write(new java.util.ArrayList<>());
		File picked = new File(Scratch.dir("ctrmap_zonelimit_save"), "code.ips");
		Object answered;
		ctrmap.Ui.record(picked);
		try {
			answered = save.invoke(panel, (Object) none);
		} finally {
			ctrmap.Ui.stopRecording();
		}
		check(picked.equals(answered) && picked.isFile(), "the zone-limit patch is saved where the user picked: answered "
				+ answered + ", " + (picked.isFile() ? "written" : "not written"));
		File here = new File("code.ips").getAbsoluteFile();
		if (here.exists()) {
			Skip.section("a code.ips is already in " + here.getParent() + ", so a cancel that wrote one could not be told");
			return;
		}
		ctrmap.Ui.record();
		try {
			answered = save.invoke(panel, (Object) none);
		} finally {
			ctrmap.Ui.stopRecording();
		}
		boolean wrote = here.exists();
		if (wrote) {
			java.nio.file.Files.delete(here.toPath());   //this check's own: it was not there before the call
		}
		check(answered == null && !wrote, "a cancelled save answers no file and writes none: answered " + answered + ", "
				+ (wrote ? "wrote " + here : "wrote nothing"));
	}

	/**
	 * Make zone-limit patch with no workspace says to load one, and with ZoneData open goes on to ask for code.bin (the
	 * 2026-10-15 shared sweep, ZoneLoadingPanel 1558, negate-if, SURVIVED: no suite pressed it). Inverted, a game with
	 * its zones open was told to load a workspace, and one with none went on to count zones it has not got. The game
	 * folder is a fresh scratch one, so no code.bin is remembered for it, the chooser is cancelled, and nothing is
	 * remembered or forgotten in the user's settings.
	 */
	static void aZoneLimitPatchIsMadeOnlyWithAWorkspace() throws Exception {
		java.lang.reflect.Field theUnsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
		theUnsafe.setAccessible(true);
		Object unsafe = theUnsafe.get(null);
		ctrmap.humaninterface.ZoneLoadingPanel panel = (ctrmap.humaninterface.ZoneLoadingPanel) unsafe.getClass()
				.getMethod("allocateInstance", Class.class).invoke(unsafe, ctrmap.humaninterface.ZoneLoadingPanel.class);
		ctrmap.WorkspaceSession was = ctrmap.Workspace.session();
		String gameDir = ctrmap.Workspace.GAMEDIR_PATH;
		List<String> none;
		List<String> open;
		File answeredNone;
		File answeredOpen;
		try {
			ctrmap.Workspace.GAMEDIR_PATH = Scratch.dir("ctrmap_zonelimit_game").getAbsolutePath();
			ctrmap.Workspace.install(null);
			none = ctrmap.Ui.record();
			try {
				answeredNone = panel.makeZoneLimitPatch();
			} finally {
				ctrmap.Ui.stopRecording();
			}
			MapResizeTest.game("zonelimit");
			open = ctrmap.Ui.record();
			try {
				answeredOpen = panel.makeZoneLimitPatch();
			} finally {
				ctrmap.Ui.stopRecording();
			}
		} finally {
			ctrmap.Workspace.GAMEDIR_PATH = gameDir;
			ctrmap.Workspace.install(was);
		}
		check(answeredNone == null && none.contains("Make zone-limit patch: Load a workspace first."),
				"with no workspace, Make zone-limit patch says to load one: " + none);
		check(answeredOpen == null && !open.toString().contains("Load a workspace first.")
				&& open.toString().contains("Pick your DECOMPRESSED code.bin"),
				"and with ZoneData open it goes on to ask for code.bin: " + open);
	}

	private static void checkEq(int exp, int got, String what) {
		if (exp != got) {
			fail(what + " (got " + got + ", expected " + exp + ")");
		}
	}

	private static void check(boolean cond, String what) {
		if (!cond) {
			fail(what);
		}
	}

	private static void fail(String what) {
		System.out.println("FAILURE: " + what);
		fails++;
	}
}
