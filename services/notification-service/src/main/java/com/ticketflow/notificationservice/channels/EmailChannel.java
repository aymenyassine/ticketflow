package com.ticketflow.notificationservice.channels;

import com.ticketflow.notificationservice.client.RecipientView;
import com.ticketflow.notificationservice.entities.NotificationChannel;
import com.ticketflow.notificationservice.entities.NotificationRequest;
import com.ticketflow.notificationservice.exceptions.MissingRecipientException;
import com.ticketflow.notificationservice.pdf.PdfDetails;
import com.ticketflow.notificationservice.pdf.TicketFlowPdfGenerator;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

@Component
public class EmailChannel implements NotificationChannelAdapter {

    private static final Logger log = LoggerFactory.getLogger(EmailChannel.class);

    private final JavaMailSender mailSender;
    private final TicketFlowPdfGenerator pdfGenerator;
    private final String mailUsername;
    private final String mailFrom;

    @Autowired
    public EmailChannel(
            ObjectProvider<JavaMailSender> mailSenderProvider,
            TicketFlowPdfGenerator pdfGenerator,
            @Value("${spring.mail.username:}") String mailUsername,
            @Value("${ticketflow.mail.from:}") String mailFrom) {
        this(mailSenderProvider.getIfAvailable(), pdfGenerator, mailUsername, mailFrom);
    }

    public EmailChannel(
            JavaMailSender mailSender,
            TicketFlowPdfGenerator pdfGenerator,
            String mailUsername,
            String mailFrom) {
        this.mailSender = mailSender;
        this.pdfGenerator = pdfGenerator;
        this.mailUsername = mailUsername == null ? "" : mailUsername.trim();
        this.mailFrom = mailFrom == null ? "" : mailFrom.trim();
    }

    @Override
    public NotificationChannel channel() {
        return NotificationChannel.EMAIL;
    }

    @Override
    public void send(NotificationRequest request, RecipientView recipient) {
        send(request, recipient, PdfDetails.empty());
    }

    @Override
    public void send(NotificationRequest request, RecipientView recipient, PdfDetails details) {
        if (recipient == null || recipient.email() == null || recipient.email().isBlank()) {
            throw new MissingRecipientException("Missing email recipient for event " + request.getEventId());
        }

        byte[] pdfBytes = pdfGenerator.supportsPdf(request.getEventType())
                ? pdfGenerator.generatePdf(request, recipient, details)
                : null;
        String pdfFilename = pdfBytes != null ? pdfGenerator.filenameFor(request) : null;

        if (mailSender == null || mailUsername.isBlank()) {
            log.info("Simulated EMAIL notification sent eventId={} correlationId={} eventType={} pdfBytes={}",
                    request.getEventId(), request.getCorrelationId(), request.getEventType(),
                    pdfBytes != null ? pdfBytes.length : 0);
            return;
        }

        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, pdfBytes != null, "UTF-8");
            String sender = !mailFrom.isBlank() ? mailFrom : mailUsername;
            helper.setFrom(sender);
            helper.setTo(recipient.email().trim());
            helper.setSubject("TicketFlow — " + request.getSubject());
            helper.setText(buildHtmlBody(request, pdfFilename), true);

            if (pdfBytes != null && pdfFilename != null) {
                helper.addAttachment(pdfFilename, new ByteArrayResource(pdfBytes), "application/pdf");
            }

            mailSender.send(message);
            log.info("SMTP EMAIL sent eventId={} correlationId={} eventType={} attachment={}",
                    request.getEventId(), request.getCorrelationId(), request.getEventType(), pdfFilename);
        } catch (MessagingException | MailException ex) {
            throw new IllegalStateException("SMTP email delivery failed for event " + request.getEventId(), ex);
        }
    }

    private static String buildHtmlBody(NotificationRequest request, String pdfFilename) {
        String attachmentNote = pdfFilename != null
                ? "<p>Vous trouverez en pièce jointe votre document officiel au format PDF (<strong>"
                + escapeHtml(pdfFilename) + "</strong>).</p>"
                : "";
        return """
                <div style="font-family:Arial,sans-serif;max-width:600px;margin:0 auto;border:1px solid #e2e8f0;border-radius:10px;overflow:hidden;">
                  <div style="background:#120f24;color:#ffffff;padding:20px 24px;border-bottom:4px solid #84cc16;">
                    <h2 style="margin:0;font-size:18px;">TicketFlow</h2>
                    <p style="margin:4px 0 0;color:#d4af37;font-size:13px;">%s</p>
                  </div>
                  <div style="padding:24px;color:#18181b;line-height:1.5;">
                    <p>Bonjour,</p>
                    <p>%s</p>
                    %s
                    <p style="color:#64748b;font-size:12px;margin-top:24px;">
                      Référence de suivi : %s
                    </p>
                  </div>
                </div>
                """.formatted(
                escapeHtml(request.getSubject()),
                escapeHtml(request.getBody()),
                attachmentNote,
                escapeHtml(request.getCorrelationId() == null ? "-" : request.getCorrelationId().toString()));
    }

    private static String escapeHtml(String input) {
        if (input == null) {
            return "";
        }
        return input.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
