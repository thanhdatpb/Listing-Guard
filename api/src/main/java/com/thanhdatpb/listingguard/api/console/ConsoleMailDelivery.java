package com.thanhdatpb.listingguard.api.console;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
@Profile("!dev")
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
@org.springframework.context.annotation.Conditional(ConsoleMagicLinkModeCondition.class)
// Sign-in is a part of the web application: a job signs nobody in and is told no mail server.
@org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication(
        type = org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type.SERVLET)
public class ConsoleMailDelivery implements MagicLinkDelivery {

    private static final Logger log = LoggerFactory.getLogger(ConsoleMailDelivery.class);

    private final JavaMailSender mailSender;
    private final ConsoleProperties properties;
    private final ConsoleMessages messages;
    /** Null when the mail goes out on the calling thread (the tests do that). */
    private final ExecutorService executor;

    /** Sends on the calling thread. */
    public ConsoleMailDelivery(JavaMailSender mailSender, ConsoleProperties properties, ConsoleMessages messages) {
        this(mailSender, properties, messages, false);
    }

    /**
     * With {@code async} (the default, {@code listing-guard.console.mail-async}) the mail goes out after the answer is chosen, so the page takes
     * as long for an address that has an account as for one that has none, and a mail server that is slow or down shows nowhere (ADR-108).
     */
    @Autowired
    public ConsoleMailDelivery(JavaMailSender mailSender, ConsoleProperties properties, ConsoleMessages messages,
                               @Value("${listing-guard.console.mail-async:true}") boolean async) {
        this.mailSender = mailSender;
        this.properties = properties;
        this.messages = messages;
        this.executor = async ? Executors.newFixedThreadPool(2, task -> {
            Thread thread = new Thread(task, "console-mail");
            thread.setDaemon(true);
            return thread;
        }) : null;
    }

    @jakarta.annotation.PreDestroy
    void close() {
        if (executor != null) {
            executor.shutdown();
        }
    }

    /**
     * Called while the sign-in request is being handled, so the e-mail is in the language of the page on which the link was
     * asked for (ADR-028): the text is made here, and only the sending may wait.
     */
    @Override
    public void send(String email, String link) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(properties.mailFrom());
        message.setTo(email);
        message.setSubject(messages.get("mail.subject"));
        message.setText(messages.get("mail.body.before") + "\n\n" + link + "\n\n" + messages.get("mail.body.after"));
        if (executor == null) {
            mailSender.send(message);
            return;
        }
        executor.execute(() -> {
            try {
                mailSender.send(message);
            } catch (RuntimeException e) {
                // no address and no link in the log
                log.warn("The sign-in e-mail was not sent: {}", e.getClass().getSimpleName());
            }
        });
    }
}
