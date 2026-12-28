package fr.litopia.services.config;

public record DiscordSettings(boolean enabled, String botToken, String channelId, String webhookUrl) {

	public boolean isComplete() {
		return !botToken.isEmpty() && !channelId.isEmpty() && !webhookUrl.isEmpty();
	}

	/** Sans les secrets : cet objet peut finir dans un journal. */
	@Override
	public String toString() {
		return "DiscordSettings[enabled=" + enabled + ", complete=" + isComplete() + "]";
	}
}
