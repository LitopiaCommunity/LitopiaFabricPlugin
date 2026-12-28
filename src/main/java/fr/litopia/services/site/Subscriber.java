package fr.litopia.services.site;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Un abonné du flux. Le serveur de jeu dépose les messages sans jamais attendre ; le fil de la connexion les écrit.
 */
final class Subscriber {

	private static final String END = "";

	private final BlockingQueue<String> queue;
	private final long pingIntervalNanos;
	private volatile boolean cut;
	private Thread writer;

	Subscriber(int capacity, Duration pingInterval) {
		this.queue = new ArrayBlockingQueue<>(capacity);
		this.pingIntervalNanos = pingInterval.toNanos();
	}

	/** @return false si l'abonné est parti, ou trop lent : il est alors coupé et devra se reconnecter */
	boolean offer(String message) {
		if (cut) {
			return false;
		}

		if (queue.offer(message)) {
			return true;
		}

		cut();
		return false;
	}

	boolean isOpen() {
		return !cut;
	}

	/** Ferme le flux une fois les messages déjà déposés écrits. */
	void finish() {
		offer(END);
	}

	/** Ferme tout de suite, même si l'écriture est bloquée : l'interruption ferme la connexion. */
	synchronized void cut() {
		cut = true;

		if (writer != null) {
			writer.interrupt();
		}
	}

	/** Écrit les messages jusqu'à la fin du flux ou au départ de l'abonné. */
	void writeTo(OutputStream output) throws IOException, InterruptedException {
		attachWriter(Thread.currentThread());

		try {
			long nextPing = System.nanoTime() + pingIntervalNanos;

			while (!cut) {
				String message = queue.poll(nextPing - System.nanoTime(), TimeUnit.NANOSECONDS);

				if (END.equals(message)) {
					return;
				}

				if (message != null) {
					write(output, message);
				}

				if (System.nanoTime() - nextPing >= 0) {
					write(output, SseFormat.PING);
					nextPing = System.nanoTime() + pingIntervalNanos;
				}
			}
		} finally {
			cut = true;
			attachWriter(null);
		}
	}

	private synchronized void attachWriter(Thread thread) {
		writer = thread;
	}

	private static void write(OutputStream output, String message) throws IOException {
		output.write(message.getBytes(StandardCharsets.UTF_8));
		output.flush();
	}
}
