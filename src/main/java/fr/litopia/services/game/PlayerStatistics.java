package fr.litopia.services.game;

import com.google.gson.JsonObject;

/** Statistiques d'un joueur, à lire uniquement sur le fil du serveur de jeu. */
public interface PlayerStatistics {

	/** Copie complète, de la même forme que « stats » dans le fichier de Minecraft : type → identifiant → valeur. */
	JsonObject export();

	LiveTotals totals();
}
