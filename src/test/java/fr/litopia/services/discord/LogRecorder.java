package fr.litopia.services.discord;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;

/** Garde tout ce qui est écrit dans le journal, exceptions comprises. */
final class LogRecorder extends AbstractAppender implements AutoCloseable {

	private final Logger root = (Logger) LogManager.getRootLogger();
	private final List<String> lines = new CopyOnWriteArrayList<>();

	LogRecorder() {
		super("essai", null, null, false, Property.EMPTY_ARRAY);
		start();
		root.addAppender(this);
	}

	@Override
	public void append(LogEvent event) {
		StringWriter text = new StringWriter();
		text.append(event.getLevel().name()).append(' ').append(event.getMessage().getFormattedMessage());

		if (event.getThrown() != null) {
			event.getThrown().printStackTrace(new PrintWriter(text));
		}

		lines.add(text.toString());
	}

	String text() {
		return String.join("\n", lines);
	}

	long count(String fragment) {
		return lines.stream().filter(line -> line.contains(fragment)).count();
	}

	@Override
	public void close() {
		root.removeAppender(this);
		stop();
	}
}
