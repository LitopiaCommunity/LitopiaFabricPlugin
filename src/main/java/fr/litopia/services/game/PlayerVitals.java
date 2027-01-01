package fr.litopia.services.game;

/** Vie et armure actuelles d'un joueur connecté, à lire uniquement sur le fil du serveur de jeu. */
@FunctionalInterface
public interface PlayerVitals {

	Vitals read();
}
