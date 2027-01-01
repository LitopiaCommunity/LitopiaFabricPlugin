package fr.litopia.services.game;

/**
 * Vie et armure d'un joueur à un instant donné.
 *
 * @param health    points de vie : 2 par cœur, 0 pour un joueur mort
 * @param maxHealth 20 sans effet ni équipement particulier
 * @param armor     points d'armure : 2 par plastron affiché en jeu, de 0 à 30
 */
public record Vitals(float health, float maxHealth, int armor) {
}
