package fr.litopia.services.game;

/** Totaux cumulés d'un joueur, jamais des écarts. */
public record LiveTotals(long distanceCm, long blocksMined, long playTimeTicks) {

	/** Le temps de jeu change à chaque instant : il ne compte pas comme un changement. */
	public boolean hasMovedOrMinedSince(LiveTotals previous) {
		return distanceCm != previous.distanceCm || blocksMined != previous.blocksMined;
	}
}
