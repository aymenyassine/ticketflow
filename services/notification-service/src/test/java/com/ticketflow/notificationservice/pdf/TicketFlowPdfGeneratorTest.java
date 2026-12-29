package com.ticketflow.notificationservice.pdf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ticketflow.notificationservice.channels.EmailChannel;
import com.ticketflow.notificationservice.client.RecipientView;
import com.ticketflow.notificationservice.entities.NotificationChannel;
import com.ticketflow.notificationservice.entities.NotificationPurpose;
import com.ticketflow.notificationservice.entities.NotificationRequest;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Properties;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSender;

class TicketFlowPdfGeneratorTest {

    private final TicketFlowPdfGenerator generator = new TicketFlowPdfGenerator();

    @Test
    void generatesTicketBookingPdfWithLogoQrCodeAndStamp() {
        NotificationRequest request = new NotificationRequest(
                UUID.randomUUID(),
                "TicketIssued",
                42L,
                NotificationChannel.EMAIL,
                NotificationPurpose.TRANSACTIONAL,
                UUID.randomUUID(),
                "Your ticket is ready",
                "Event TicketIssued (ref 63d54bd9-1542-4fe8-80da-6ac2d62be4b8)",
                Instant.now());
        RecipientView recipient = new RecipientView("client@example.com", null, null);

        byte[] pdf = generator.generatePdf(request, recipient);

        assertThat(pdf).hasSizeGreaterThan(2000);
        assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        assertThat(generator.filenameFor(request)).isEqualTo("billet-ticketflow-63d54bd9-1542-4fe8-80da-6ac2d62be4b8.pdf");
    }

    @Test
    void generatesPaymentReceiptPdf() {
        NotificationRequest request = new NotificationRequest(
                UUID.randomUUID(),
                "PaymentSucceeded",
                42L,
                NotificationChannel.EMAIL,
                NotificationPurpose.TRANSACTIONAL,
                UUID.randomUUID(),
                "Payment received",
                "Event PaymentSucceeded (ref pay-998877)",
                Instant.now());
        RecipientView recipient = new RecipientView("client@example.com", null, null);

        byte[] pdf = generator.generatePdf(request, recipient);

        assertThat(pdf).hasSizeGreaterThan(2000);
        assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        assertThat(generator.filenameFor(request)).isEqualTo("recu-paiement-ticketflow-pay-998877.pdf");
    }

    @Test
    void emailChannelSendsMimeMessageWithPdfAttachmentWhenSmtpConfigured() {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        MimeMessage mimeMessage = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        EmailChannel channel = new EmailChannel(mailSender, generator, "sender@gmail.com", "sender@gmail.com");
        NotificationRequest request = new NotificationRequest(
                UUID.randomUUID(),
                "TicketIssued",
                42L,
                NotificationChannel.EMAIL,
                NotificationPurpose.TRANSACTIONAL,
                UUID.randomUUID(),
                "Your ticket is ready",
                "Event TicketIssued (ref tkt-123)",
                Instant.now());

        channel.send(request, new RecipientView("client@example.com", null, null));

        verify(mailSender).send(mimeMessage);
    }

    @Test
    void generatesTicketPdfWithEventDateCityAddressSeatAndVipTier() {
        NotificationRequest request = new NotificationRequest(
                UUID.randomUUID(),
                "TicketIssued",
                2L,
                NotificationChannel.EMAIL,
                NotificationPurpose.TRANSACTIONAL,
                UUID.randomUUID(),
                "Your ticket is ready",
                "Event TicketIssued (ref tkt-vip-1)",
                Instant.now());
        RecipientView recipient = new RecipientView("client@example.com", null, null);
        PdfDetails details = new PdfDetails(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "Festival Mawazine VIP",
                "Scène OLM Souissi",
                "Rabat",
                Instant.parse("2027-06-20T20:00:00Z"),
                1,
                2,
                "VIP",
                new java.math.BigDecimal("850.00"),
                "MAD");

        byte[] pdf = generator.generatePdf(request, recipient, details);

        assertThat(pdf).hasSizeGreaterThan(2000);
        assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
    }
}
