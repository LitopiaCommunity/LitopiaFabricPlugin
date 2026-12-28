package fr.litopia.services.game;

import java.util.Optional;

import com.google.gson.JsonObject;

/**
 * Statistiques d'un joueur, à lire uniquement sur le fil du serveur de jeu.
 *
 * <p>Les deux exports ont la même forme que « stats » dans le fichier de Minecraft : type → identifiant → valeur.
 * Chacun devient le point de comparaison du suivant.
 */
public interface PlayerStatistics {

	/** Toutes les statistiques. */
	JsonObject exportAll();

	/**
	 * Les statistiques qui ont changé depuis le dernier export.
	 *
	 * @param evenIfIdle faux pour ne rien exporter si seules ont changé des durées qui avancent toutes seules,
	 *                   comme le temps de jeu
	 */
	Optional<LiveChanges> exportChanges(boolean evenIfIdle);
}
