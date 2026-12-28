package fr.litopia.services.discord;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.entities.IncomingWebhookClient;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.Message.MentionType;
import net.dv8tion.jda.api.entities.SelfUser;
import net.dv8tion.jda.api.entities.Webhook;
import net.dv8tion.jda.api.entities.WebhookClient;
import net.dv8tion.jda.api.entities.channel.middleman.MessageChannel;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.events.session.ReadyEvent;
import net.dv8tion.jda.api.events.session.ShutdownEvent;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.exceptions.InvalidTokenException;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.requests.CloseCode;
import net.dv8tion.jda.api.requests.GatewayIntent;

import fr.litopia.services.config.DiscordSettings;

/**
 * Le bot écoute le salon ; le webhook y écrit.
 *
 * <p>Le jeton du bot sert aussi au site (Litobot) : rien ici ne touche à ses commandes, à son profil ou à sa
 * présence. Les messages d'exception ne sont jamais écrits tels quels, ils peuvent contenir un secret.
 */
public final class JdaDiscordConnection extends ListenerAdapter implements DiscordConnection {

	private static final Logger LOGGER = LoggerFactory.getLogger("litopia_services");

	private static final Pattern SNOWFLAKE = Pattern.compile("\\d{1,19}");
	private static final int MAX_WAITING_MESSAGES = 200;
	private static final Duration FIRST_RETRY_DELAY = Duration.ofSeconds(30);
	private static final Duration LONGEST_RETRY_DELAY = Duration.ofMinutes(5);

	/** Temps laissé à Discord pour fermer la connexion, une fois les derniers messages partis. */
	private static final Duration CLOSING_TIMEOUT = Duration.ofSeconds(1);

	/** Fermeture décidée de ce côté-ci, par exemple après une connexion ratée : elle est déjà expliquée ailleurs. */
	private static final int NORMAL_CLOSURE = 1000;

	/** Au-delà, un message de jeu n'a plus d'intérêt : il est abandonné. */
	private static final Duration MESSAGE_LIFETIME = Duration.ofMinutes(5);

	/** Nombre de fils que JDA donne lui-même à la tâche qui surveille les limites de débit. */
	private static final int RATE_LIMIT_THREADS = 2;

	private record WaitingMessage(OutgoingMessage message, Instant deadline) {
	}

	private final DiscordSettings settings;
	private final UnaryOperator<JDABuilder> customization;
	private final Clock clock;
	private final AtomicBoolean webhookFailing = new AtomicBoolean();

	private BiConsumer<String, String> onMessage;
	private Thread connector;

	// Protégés par le verrou de l'objet.
	private final Queue<WaitingMessage> waitingMessages = new ArrayDeque<>();
	private JDA jda;
	private IncomingWebhookClient webhook;
	private int messagesBeingSent;
	private boolean closed;

	public JdaDiscordConnection(DiscordSettings settings) {
		this(settings, UnaryOperator.identity(), Clock.systemUTC());
	}

	/** Les essais remplacent les adresses de Discord par celles d'un faux serveur local. */
	JdaDiscordConnection(DiscordSettings settings, UnaryOperator<JDABuilder> customization, Clock clock) {
		this.settings = settings;
		this.customization = customization;
		this.clock = clock;
	}

	/** @return ce qui empêche d'utiliser ces réglages, sans citer leur valeur */
	public static Optional<String> findProblem(DiscordSettings settings) {
		if (!settings.isComplete()) {
			return Optional.of("remplir discord.botToken, discord.channelId et discord.webhookUrl");
		}

		if (!SNOWFLAKE.matcher(settings.channelId()).matches()) {
			return Optional.of("discord.channelId doit être l'identifiant du salon, un nombre");
		}

		if (!Webhook.WEBHOOK_URL.matcher(settings.webhookUrl()).matches()) {
			return Optional.of("discord.webhookUrl n'est pas une adresse de webhook Discord");
		}

		return Optional.empty();
	}

	@Override
	public void start(BiConsumer<String, String> messageReceiver) {
		onMessage = messageReceiver;
		connector = Thread.ofPlatform().daemon().name("litopia-discord").start(this::connectUntilSuccess);
	}

	private void connectUntilSuccess() {
		Duration retryDelay = FIRST_RETRY_DELAY;

		while (!isClosed()) {
			try {
				useConnection(connect());
				return;
			} catch (InvalidTokenException | IllegalArgumentException exception) {
				LOGGER.error("Pont Discord éteint : le jeton du bot (discord.botToken) est refusé");
				close();
				return;
			} catch (RuntimeException exception) {
				if (isClosed()) {
					return;
				}

				LOGGER.error("Discord injoignable ({}), nouvel essai dans {} s",
						describe(exception), retryDelay.toSeconds());
			}

			if (!sleep(retryDelay)) {
				return;
			}

			Duration doubled = retryDelay.multipliedBy(2);
			retryDelay = doubled.compareTo(LONGEST_RETRY_DELAY) < 0 ? doubled : LONGEST_RETRY_DELAY;
		}
	}

	/** Attend la réponse de Discord : à n'appeler que sur le fil de connexion. */
	private JDA connect() {
		EnumSet<GatewayIntent> intents = EnumSet.of(GatewayIntent.GUILD_MESSAGES, GatewayIntent.MESSAGE_CONTENT);
		// Les fils par défaut de JDA retiendraient Java à l'arrêt tant que Discord ne répond pas.
		ThreadFactory threads = Thread.ofPlatform().daemon().name("litopia-discord-", 0).factory();
		JDABuilder builder = JDABuilder.createLight(settings.botToken(), intents)
				.setEnableShutdownHook(false)
				.setRateLimitScheduler(Executors.newScheduledThreadPool(RATE_LIMIT_THREADS, threads), true)
				.setRateLimitElastic(Executors.newCachedThreadPool(threads), true)
				.addEventListeners(this);
		return customization.apply(builder).build();
	}

	private synchronized void useConnection(JDA connection) {
		if (closed) {
			connection.shutdownNow();
			return;
		}

		jda = connection;
		webhook = WebhookClient.createClient(connection, settings.webhookUrl());

		Instant now = clock.instant();

		while (!waitingMessages.isEmpty()) {
			WaitingMessage waiting = waitingMessages.remove();

			if (waiting.deadline().isAfter(now)) {
				post(waiting.message(), waiting.deadline());
			}
		}
	}

	@Override
	public synchronized void send(OutgoingMessage message) {
		if (closed) {
			return;
		}

		Instant deadline = clock.instant().plus(MESSAGE_LIFETIME);

		if (webhook != null) {
			post(message, deadline);
			return;
		}

		if (waitingMessages.size() == MAX_WAITING_MESSAGES) {
			waitingMessages.remove();
		}

		waitingMessages.add(new WaitingMessage(message, deadline));
	}

	/** Met le message dans la file de JDA, qui l'enverra depuis ses propres fils en respectant l'ordre. */
	private void post(OutgoingMessage message, Instant deadline) {
		messagesBeingSent++;

		try {
			webhook.sendMessage(message.content())
					.setUsername(usernameOf(message))
					.setAvatarUrl(avatarOf(message))
					.setAllowedMentions(EnumSet.of(MentionType.USER))
					.deadline(deadline.toEpochMilli())
					.queue(sent -> onSent(), this::onSendingFailure);
		} catch (RuntimeException exception) {
			onSendingFailure(exception);
		}
	}

	private void onSent() {
		webhookFailing.set(false);
		countSendingEnd();
	}

	private void onSendingFailure(Throwable failure) {
		logWebhookFailure(failure);
		countSendingEnd();
	}

	private synchronized void countSendingEnd() {
		messagesBeingSent--;
		notifyAll();
	}

	private String usernameOf(OutgoingMessage message) {
		if (message.author() != null) {
			return message.author().name();
		}

		return BridgeTexts.webhookName(jda.getSelfUser().getName());
	}

	private String avatarOf(OutgoingMessage message) {
		if (message.author() != null) {
			return message.author().avatarUrl();
		}

		SelfUser bot = jda.getSelfUser();
		return bot.getEffectiveAvatarUrl();
	}

	/** Une seule ligne tant que la panne dure, pour ne pas remplir le journal à chaque message. */
	private void logWebhookFailure(Throwable failure) {
		if (!webhookFailing.getAndSet(true)) {
			LOGGER.error("Message non transmis à Discord ({}). Les échecs suivants ne seront pas répétés ; "
					+ "si le webhook a été supprimé, corriger discord.webhookUrl", describe(failure));
		}
	}

	@Override
	public void onReady(ReadyEvent event) {
		LOGGER.info("Pont Discord allumé");

		if (event.getJDA().getChannelById(MessageChannel.class, settings.channelId()) == null) {
			LOGGER.error("Le bot ne voit pas le salon indiqué dans discord.channelId : rien n'arrivera de Discord");
		}
	}

	@Override
	public void onMessageReceived(MessageReceivedEvent event) {
		Message message = event.getMessage();

		if (!event.getChannel().getId().equals(settings.channelId())) {
			return;
		}

		if (event.getAuthor().isBot() || event.isWebhookMessage() || message.getType().isSystem()) {
			return;
		}

		onMessage.accept(event.getAuthor().getName(), message.getContentRaw());
	}

	@Override
	public void onShutdown(ShutdownEvent event) {
		if (isClosed() || event.getCode() == NORMAL_CLOSURE) {
			return;
		}

		if (event.getCloseCode() == CloseCode.DISALLOWED_INTENTS) {
			LOGGER.error("Pont Discord éteint : activer « Message Content Intent » pour ce bot "
					+ "sur https://discord.com/developers/applications, puis redémarrer le serveur");
		} else {
			LOGGER.error("Pont Discord éteint : Discord a fermé la connexion (code {})", event.getCode());
		}

		close();
	}

	@Override
	public void stop(Duration timeout) {
		JDA connection = close();

		if (connector != null) {
			connector.interrupt();
		}

		if (connection == null) {
			return;
		}

		try {
			boolean allSent = waitForLastMessages(timeout);
			connection.shutdown();

			if (!allSent || !connection.awaitShutdown(CLOSING_TIMEOUT)) {
				connection.shutdownNow();
			}
		} catch (InterruptedException exception) {
			connection.shutdownNow();
			Thread.currentThread().interrupt();
		}
	}

	/**
	 * JDA n'attend pas la fin d'un envoi déjà commencé : les messages sont comptés ici.
	 *
	 * @return faux si le temps est écoulé avant la fin des envois
	 */
	private synchronized boolean waitForLastMessages(Duration timeout) throws InterruptedException {
		long deadline = System.nanoTime() + timeout.toNanos();

		while (messagesBeingSent > 0) {
			long remaining = deadline - System.nanoTime();

			if (remaining <= 0) {
				LOGGER.warn("Arrêt du pont Discord : les derniers messages n'ont pas eu le temps de partir ({})",
						messagesBeingSent);
				// Leur annulation n'est pas une panne du webhook.
				webhookFailing.set(true);
				return false;
			}

			TimeUnit.NANOSECONDS.timedWait(this, remaining);
		}

		return true;
	}

	private synchronized JDA close() {
		closed = true;
		waitingMessages.clear();
		return jda;
	}

	private synchronized boolean isClosed() {
		return closed;
	}

	/** Décrit une erreur sans reprendre son message, qui peut contenir le jeton ou l'adresse du webhook. */
	private static String describe(Throwable failure) {
		if (!(failure instanceof ErrorResponseException refusal)) {
			return failure.getClass().getSimpleName();
		}

		Exception networkFailure = refusal.getResponse().getException();
		return networkFailure == null ? "erreur " + refusal.getErrorCode() : networkFailure.getClass().getSimpleName();
	}

	private static boolean sleep(Duration duration) {
		try {
			Thread.sleep(duration);
			return true;
		} catch (InterruptedException exception) {
			return false;
		}
	}
}
