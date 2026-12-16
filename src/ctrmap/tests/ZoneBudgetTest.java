package ctrmap.tests;

import ctrmap.formats.containers.ZO;
import ctrmap.formats.garc.LZ11;
import ctrmap.formats.zone.Zone;
import ctrmap.formats.zone.ZoneBudget;
import ctrmap.gamedef.GameType;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Random;

/** Exercise both ORAS field buffers and verify that a refusal precedes the first file write. */
public class ZoneBudgetTest {
	private static void require(boolean value, String reason) {
		if (!value) throw new AssertionError(reason);
	}

	private static void refused(Runnable action, String reason) {
		try {
			action.run();
		} catch (IllegalStateException ex) {
			require(ex.getMessage().contains(reason), ex.getMessage());
			return;
		}
		throw new AssertionError("Expected refusal mentioning " + reason);
	}

	private static byte[] zone(int size, boolean noisy) {
		byte[][] parts = {new byte[56], ZoneWrittenElsewhereTest.noRecords(), HandedGameTest.amx(),
				new byte[0], new byte[0]};
		parts[4] = new byte[size - HandedGameTest.container("ZO", parts).length];
		if (noisy) new Random(7).nextBytes(parts[4]);
		return HandedGameTest.container("ZO", parts);
	}

	public static void main(String[] args) throws Exception {
		ZoneBudget.check(2, zone(19031, false));
		refused(() -> ZoneBudget.check(2, zone(19032, false)), "19032 bytes uncompressed");
		byte[] noisy = zone(18000, true);
		require(LZ11.compress(noisy).length >= 19032, "control must overflow compressed buffer only");
		refused(() -> ZoneBudget.check(2, noisy), "bytes compressed");
		byte[] both = zone(15000, true);
		require(both.length + LZ11.compress(both).length > 19032, "control exceeds limit only in sum");
		ZoneBudget.check(2, both);
		ZoneBudget.checkStory(4, 36863);
		refused(() -> ZoneBudget.checkStory(4, 36864), "Story text 4");

		File file = new File(Scratch.dir("map_budget"), "536");
		for (byte[] original : new byte[][]{zone(19032, false), noisy}) {
			Files.write(file.toPath(), original);
			ZO zo = new ZO(file, ZoneWrittenElsewhereTest.FILES);
			Zone map = new Zone(zo, GameType.ORAS);
			map.header.textID = 10;
			map.entities.modified = true;
			refused(map::store, "Map 536");
			require(map.entities.modified, "refusal must preserve pending events");
			require(Arrays.equals(original, Files.readAllBytes(file.toPath())), "header must stay untouched on refusal");
			Zone xy = new Zone(zo, GameType.XY);
			xy.header.textID = 11;
			xy.store();
			require(xy.reread().header.textID == 11, "ORAS checks must leave XY alone");
		}

		Files.write(file.toPath(), zone(19020, false));
		ZO zo = new ZO(file, ZoneWrittenElsewhereTest.FILES);
		byte[] event = ZoneWrittenElsewhereTest.oneWarp();
		refused(() -> ZoneBudget.check(zo, null, event, null), "bytes uncompressed");
		// A smaller replacement script fits alongside the larger event list.
		ZoneBudget.check(zo, null, event, new byte[40]);
		Zone map = new Zone(zo, GameType.ORAS);
		map.header.textID = 12;
		map.store();
		require(map.reread().header.textID == 12, "an edit inside the limit saves");
		System.out.println("ZoneBudgetTest PASS");
	}
}
