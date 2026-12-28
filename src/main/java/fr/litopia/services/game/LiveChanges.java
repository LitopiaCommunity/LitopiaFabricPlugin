package fr.litopia.services.game;

import com.google.gson.JsonObject;

/**
 * Relevé d'un joueur en train de jouer. Toutes les valeurs sont des totaux cumulés, jamais des écarts.
 *
 * @param stats seulement les statistiques qui ont changé : type → identifiant → valeur
 */
public record LiveChanges(long distanceCm, long blocksMined, long playTimeTicks, JsonObject stats) {
}
