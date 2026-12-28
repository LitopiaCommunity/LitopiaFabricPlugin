package fr.litopia.services.discord;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler.HandshakeComplete;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.requests.RestConfig;
import net.dv8tion.jda.api.utils.SessionControllerAdapter;

/** Faux Discord local : le strict nécessaire pour qu'un vrai JDA se connecte, écrive et reçoive des messages. */
final class FakeDiscord implements AutoCloseable {

	static final String BOT_TOKEN = "jeton-du-bot";
	static final String WEBHOOK_TOKEN = "secret-du-webhook";
	static final String WEBHOOK_URL = "https://discord.com/api/webhooks/42/" + WEBHOOK_TOKEN;
	static final String CHANNEL_ID = "100";

	private static final String BOT = "{\"id\":\"1\",\"username\":\"Litobot\",\"discriminator\":\"0\",\"avatar\":\"abc\",\"bot\":true}";
	private static final int IDENTIFY = 2;

	final BlockingQueue<JsonObject> postedMessages = new LinkedBlockingQueue<>();
	final BlockingQueue<String> otherRequests = new LinkedBlockingQueue<>();
	final CompletableFuture<JsonObject> identify = new CompletableFuture<>();
	final CountDownLatch silentRequest = new CountDownLatch(1);

	/** Réglages à changer avant la connexion. */
	volatile int webhookStatus = 200;
	volatile long webhookDelayMillis;
	volatile int refusalCode;
	/** Accepte les requêtes sans jamais y répondre. */
	volatile boolean silent;

	private final CountDownLatch closing = new CountDownLatch(1);
	private final HttpServer rest;
	private final EventLoopGroup gatewayThreads = new MultiThreadIoEventLoopGroup(1, NioIoHandler.newFactory());
	private final Channel gateway;
	private volatile Channel client;
	private int sequence;

	FakeDiscord() throws Exception {
		InetSocketAddress anyPort = new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
		rest = HttpServer.create(anyPort, 0);
		rest.createContext("/", this::answer);
		rest.start();

		gateway = new ServerBootstrap()
				.group(gatewayThreads)
				.channel(NioServerSocketChannel.class)
				.childHandler(new GatewayInitializer())
				.bind(anyPort).sync().channel();
	}

	/** Remplace les deux adresses de Discord : sans la seconde, JDA joindrait le vrai Discord. */
	JDABuilder redirect(JDABuilder builder) {
		String restUrl = "http://127.0.0.1:" + rest.getAddress().getPort() + "/";
		String gatewayUrl = "ws://127.0.0.1:" + ((InetSocketAddress) gateway.localAddress()).getPort() + "/";

		return builder
				.setRestConfig(new RestConfig().setBaseUrl(restUrl))
				.setSessionController(new SessionControllerAdapter() {
					@Override
					public String getGateway() {
						return gatewayUrl;
					}
				});
	}

	/** Envoie un message du salon, comme si un membre venait de l'écrire. */
	void writeInChannel(String channelId, String author, boolean isBot, int type, String content) {
		String event = """
				{"id":"%d","channel_id":"%s","guild_id":"10","type":%d,"content":"%s","timestamp":"2026-01-01T00:00:00Z",
				"author":{"id":"7","username":"%s","discriminator":"0","avatar":null,"bot":%b},
				"member":{"roles":[],"joined_at":"2026-01-01T00:00:00Z","deaf":false,"mute":false},
				"attachments":[],"embeds":[],"mentions":[],"mention_roles":[],"mention_everyone":false,
				"pinned":false,"tts":false}""".formatted(1000 + sequence, channelId, type, content, author, isBot);
		dispatch("MESSAGE_CREATE", event);
	}

	@Override
	public void close() {
		closing.countDown();
		rest.stop(0);
		gateway.close();
		gatewayThreads.shutdownGracefully();
	}

	private void answer(HttpExchange exchange) throws IOException {
		try (exchange) {
			if (silent) {
				silentRequest.countDown();
				await(closing);
				return;
			}

			String path = exchange.getRequestURI().getPath();
			String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);

			if (path.equals("/users/@me") && exchange.getRequestMethod().equals("GET")) {
				boolean accepted = exchange.getRequestHeaders().getFirst("authorization").equals("Bot " + BOT_TOKEN);
				respond(exchange, accepted ? 200 : 401, accepted ? BOT : "{\"code\":0,\"message\":\"401: Unauthorized\"}");
			} else if (path.equals("/webhooks/42/" + WEBHOOK_TOKEN)) {
				receive(exchange, body);
			} else {
				otherRequests.add(exchange.getRequestMethod() + " " + path);
				respond(exchange, 404, "{\"code\":0,\"message\":\"inconnu\"}");
			}
		}
	}

	private void receive(HttpExchange exchange, String body) throws IOException {
		sleep(webhookDelayMillis);
		postedMessages.add(JsonParser.parseString(body).getAsJsonObject());

		if (webhookStatus != 200) {
			respond(exchange, webhookStatus, "{\"code\":10015,\"message\":\"Unknown Webhook\"}");
			return;
		}

		respond(exchange, 200, """
				{"id":"500","channel_id":"100","type":0,"content":"","timestamp":"2026-01-01T00:00:00Z","webhook_id":"42",
				"author":{"id":"42","username":"x","discriminator":"0000","avatar":null,"bot":true},
				"attachments":[],"embeds":[],"mentions":[],"mention_roles":[],"mention_everyone":false,
				"pinned":false,"tts":false}""");
	}

	private static void respond(HttpExchange exchange, int status, String json) throws IOException {
		byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().set("Content-Type", "application/json");
		exchange.sendResponseHeaders(status, bytes.length);
		exchange.getResponseBody().write(bytes);
	}

	private void onClientMessage(Channel channel, String text) {
		JsonObject message = JsonParser.parseString(text).getAsJsonObject();

		if (message.get("op").getAsInt() != IDENTIFY) {
			return;
		}

		identify.complete(message.getAsJsonObject("d"));

		if (refusalCode != 0) {
			channel.writeAndFlush(new CloseWebSocketFrame(refusalCode, "refus"));
			return;
		}

		client = channel;
		dispatch("READY", """
				{"v":10,"user":%s,"guilds":[{"id":"10","unavailable":true}],"session_id":"s","private_channels":[],
				"resume_gateway_url":"ws://127.0.0.1:1","application":{"id":"1","flags":0}}""".formatted(BOT));
		dispatch("GUILD_CREATE", """
				{"id":"10","name":"Litopia","owner_id":"7","member_count":1,"afk_timeout":300,"large":false,"unavailable":false,
				"joined_at":"2026-01-01T00:00:00Z","roles":[{"id":"10","name":"@everyone","permissions":"1024",
				"position":0,"color":0,"colors":{"primary_color":0},"hoist":false,"managed":false,"mentionable":false}],
				"emojis":[],"stickers":[],"features":[],"threads":[],"voice_states":[],"presences":[],
				"stage_instances":[],"guild_scheduled_events":[],
				"channels":[{"id":"100","type":0,"name":"minecraft","position":0,"permission_overwrites":[]},
				{"id":"101","type":0,"name":"autre","position":1,"permission_overwrites":[]}],
				"members":[{"user":%s,"roles":[],"joined_at":"2026-01-01T00:00:00Z","deaf":false,"mute":false}]}
				""".formatted(BOT));
	}

	private void dispatch(String type, String data) {
		sequence++;
		String text = "{\"op\":0,\"s\":" + sequence + ",\"t\":\"" + type + "\",\"d\":" + data + "}";
		client.writeAndFlush(new TextWebSocketFrame(text));
	}

	private static void await(CountDownLatch signal) {
		try {
			signal.await();
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
		}
	}

	private static void sleep(long milliseconds) {
		try {
			Thread.sleep(milliseconds);
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
		}
	}

	private final class GatewayInitializer extends ChannelInitializer<Channel> {

		@Override
		protected void initChannel(Channel channel) {
			channel.pipeline().addLast(new HttpServerCodec());
			channel.pipeline().addLast(new HttpObjectAggregator(65_536));
			channel.pipeline().addLast(new WebSocketServerProtocolHandler("/", true));
			channel.pipeline().addLast(new GatewayHandler());
		}
	}

	private final class GatewayHandler extends SimpleChannelInboundHandler<TextWebSocketFrame> {

		@Override
		public void userEventTriggered(ChannelHandlerContext context, Object event) {
			if (event instanceof HandshakeComplete) {
				String hello = "{\"op\":10,\"d\":{\"heartbeat_interval\":60000}}";
				context.writeAndFlush(new TextWebSocketFrame(hello));
			}
		}

		@Override
		protected void channelRead0(ChannelHandlerContext context, TextWebSocketFrame frame) {
			onClientMessage(context.channel(), frame.text());
		}
	}
}
