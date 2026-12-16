package com.yaskulsky.equivox.gameObjs;

/**
 * Balance knobs for Stellar Condenser — tune here.
 */
public final class StellarCondenserBalance {

	public static final int RADIUS = 12;
	/** Soft per-minute EMC cap from non-boss kills (resets every 1200 ticks). */
	public static final long SOFT_CAP_PER_MINUTE = 16_384;
	/** Minimum ticks between awarding echo EMC for any kill. */
	public static final int KILL_COOLDOWN_TICKS = 2;
	/** Cooldown after a boss echo payout. */
	public static final int BOSS_COOLDOWN_TICKS = 20 * 60 * 5; // 5 minutes
	public static final long BOSS_EMC = 32_768;

	public static final long EMC_ZOMBIE = 64;
	public static final long EMC_SKELETON = 64;
	public static final long EMC_CREEPER = 96;
	public static final long EMC_ENDERMAN = 512;
	public static final long EMC_WITHER_SKELETON = 256;
	public static final long EMC_PIGLIN = 80;
	public static final long EMC_DEFAULT_ANIMAL = 16;
	public static final long EMC_DEFAULT_MONSTER = 48;

	private StellarCondenserBalance() {
	}
}
