package fr.litopia.services.config;

/** Configuration illisible. Le message ne contient jamais de valeur lue dans le fichier. */
public class ConfigException extends Exception {

	public ConfigException(String message) {
		super(message);
	}
}
