package fr.litopia.services.config;

public record SiteSettings(boolean enabled, String bindAddress, int port, String token) {

	public boolean isComplete() {
		return !token.isEmpty();
	}

	/** Sans le jeton : cet objet peut finir dans un journal. */
	@Override
	public String toString() {
		return "SiteSettings[enabled=" + enabled + ", bindAddress=" + bindAddress + ", port=" + port
				+ ", complete=" + isComplete() + "]";
	}
}
