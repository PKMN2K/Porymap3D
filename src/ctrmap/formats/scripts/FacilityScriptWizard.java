package ctrmap.formats.scripts;

import ctrmap.scripts.GfHash;

/**
 * Emits Battle-facility script subroutines that call engine natives directly,
 * built on the reverse-engineered ORAS native table (see {@link GfHash}) and
 * installed as new dispatch cases via {@link TalkerScriptWizard#installCase}.
 *
 * <p>The BP grant frame is copied verbatim from the retail Battle Maison /
 * Battle Institute lobby scripts (zones 448 and 517), which award BP with
 * exactly {@code PlayerGetBP(); ALT = amount; ADD; PlayerSetBP(sum)} - the only
 * change here is loading the amount as a constant instead of a call parameter.
 * The native library still has to be loaded for the selected map.
 */
public class FacilityScriptWizard {

	public static final String BP_UNAVAILABLE =
			"This map has no verified Battle Point support. Remove the BP command or use a copy of map 448 or 517.";

	/**
	 * The two original maps declaring both BP calls use a dedicated native library mask.
	 * ZoneLimitPatch carries over that mask for added maps by matching the source header tag.
	 * Declaring the hashes on an ordinary map alone cannot load that library.
	 */
	public static boolean supportsBattlePoints(int zoneId, ctrmap.formats.zone.Zone zone) {
		if (zone == null || zone.s == null || zone.header == null) return false;
		boolean copy = zoneId >= ctrmap.formats.codepatch.ZoneLimitPatch.BASE_ZONES;
		int tag = zone.header.script;
		if (!((zoneId == 448 || copy) && tag == 55 || (zoneId == 517 || copy) && tag == 12)) return false;
		boolean get = false, set = false;
		int getHash = GfHash.hashForName("PlayerGetBP"), setHash = GfHash.hashForName("PlayerSetBP");
		for (PawnPrefixEntry entry : zone.s.natives) {
			if (entry.data.length < 2) continue;
			get |= entry.data[1] == getHash;
			set |= entry.data[1] == setHash;
		}
		return get && set;
	}

	/**
	 * Adds {@code amount} Battle Points to the player (clamped by the engine to 9999), given ONCE when
	 * {@code onceFlag} is an event flag: retail's one-time guard (see {@link PawnEmitter}) around the
	 * grant, so a second talk finds the flag set and grants nothing (F085). -1 grants on every talk, as
	 * before. The flag is not chosen here: {@code ctrmap.ScriptFlags} says which a game's scripts
	 * already name.
	 *
	 * @param measured the game the zone is from, already asked (NpcTemplates.measuredOn): the
	 * native names and the BP frame are ORAS's
	 */
	public static int addGiveBpScript(NpcTemplates.Measured measured, GFLPawnScript script, int amount, int onceFlag) {
		NpcTemplates.asked(measured);
		script.decompressThis();
		if (amount == 0) {
			throw new IllegalArgumentException("BP amount must be non-zero.");
		}
		PawnEmitter e = new PawnEmitter(script);
		e.ins(PawnInstruction.Commands.PROC, 0);
		PawnInstruction once = onceFlag < 0 ? null : e.openOnce(script, onceFlag);
		//THE NATIVES AFTER THE GUARD (2026-10-14): openOnce refuses a flag before it touches the script, and these were
		//added first - so a grant refused for its flag left two natives in the script it refused to change
		int getBP = PawnEmitter.findOrAddNative(script, GfHash.hashForName("PlayerGetBP"));
		int setBP = PawnEmitter.findOrAddNative(script, GfHash.hashForName("PlayerSetBP"));
		e.sysreq(getBP, 0);                                   // PRI = current BP
		e.ins(PawnInstruction.Commands.CONST_ALT, amount);    // ALT = amount
		e.ins(PawnInstruction.Commands.ADD, 0);               // PRI = BP + amount
		e.ins(PawnInstruction.Commands.PUSH_PRI, 0);          // push new value
		e.sysreq(setBP, 4);                                   // PlayerSetBP(new)
		if (once != null) {
			e.closeOnce(script, once, onceFlag);
		}
		e.ins(PawnInstruction.Commands.ZERO_PRI, 0);
		e.ins(PawnInstruction.Commands.RETN, 0);
		return TalkerScriptWizard.installCase(measured, script, e.body);
	}

}
