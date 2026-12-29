package com.ticketflow.notificationservice.pdf;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.Image;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import com.ticketflow.notificationservice.client.RecipientView;
import com.ticketflow.notificationservice.entities.NotificationRequest;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Generates colored, TicketFlow-branded PDF documents (booking/ticket with QR code and payment receipt)
 * including the TicketFlow logo, a "TF" monogram signature, and an official circular stamp.
 */
@Component
public class TicketFlowPdfGenerator {

    private static final Color HEADER_DARK = new Color(18, 15, 36);
    private static final Color ACCENT_GOLD = new Color(212, 175, 55);
    private static final Color ACCENT_LIME = new Color(132, 204, 22);
    private static final Color ACCENT_EMERALD = new Color(16, 185, 129);
    private static final Color ACCENT_VIOLET = new Color(109, 40, 217);
    private static final Color CARD_BG = new Color(248, 247, 255);
    private static final Color BORDER_LIGHT = new Color(221, 214, 254);
    private static final Color TEXT_DARK = new Color(24, 24, 27);
    private static final Color TEXT_MUTED = new Color(100, 116, 139);
    private static final Color STAMP_COLOR = new Color(79, 70, 229);

    private static final Pattern REF_PATTERN = Pattern.compile("\\(ref\\s+([^)]+)\\)");
    private static final DateTimeFormatter DATE_FMT =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm 'UTC'").withZone(ZoneId.of("UTC"));

    public boolean supportsPdf(String eventType) {
        return "TicketIssued".equals(eventType)
                || "BookingConfirmed".equals(eventType)
                || "PaymentSucceeded".equals(eventType);
    }

    public String filenameFor(NotificationRequest request) {
        String ref = extractRef(request);
        if ("PaymentSucceeded".equals(request.getEventType())) {
            return "recu-paiement-ticketflow-" + ref + ".pdf";
        }
        return "billet-ticketflow-" + ref + ".pdf";
    }

    public byte[] generatePdf(NotificationRequest request, RecipientView recipient) {
        return generatePdf(request, recipient, PdfDetails.empty());
    }

    public byte[] generatePdf(NotificationRequest request, RecipientView recipient, PdfDetails details) {
        PdfDetails safeDetails = details == null ? PdfDetails.empty() : details;
        if ("PaymentSucceeded".equals(request.getEventType())) {
            return generatePaymentReceiptPdf(request, recipient, safeDetails);
        }
        return generateTicketBookingPdf(request, recipient, safeDetails);
    }

    public byte[] generateTicketBookingPdf(NotificationRequest request, RecipientView recipient) {
        return generateTicketBookingPdf(request, recipient, PdfDetails.empty());
    }

    public byte[] generateTicketBookingPdf(
            NotificationRequest request, RecipientView recipient, PdfDetails details) {
        String ref = extractRef(request);
        String qrContent = "TICKETFLOW|EVENT=" + request.getEventType()
                + "|REF=" + ref
                + (details.bookingId() != null ? "|BOOKING=" + details.bookingId() : "")
                + (details.seatNo() != null ? "|SEAT=" + details.seatNo() : "")
                + (details.tierLabel() != null ? "|TIER=" + details.tierLabel() : "")
                + (details.quantity() != null ? "|QTY=" + details.quantity() : "")
                + "|CORR=" + safe(request.getCorrelationId());

        return renderPdf(
                "BILLET & CONFIRMATION DE RÉSERVATION",
                "Document officiel d'accès & confirmation TicketFlow",
                ACCENT_LIME,
                request,
                recipient,
                details,
                ref,
                "CONFIRMÉ",
                ACCENT_LIME,
                qrContent
        );
    }

    public byte[] generatePaymentReceiptPdf(NotificationRequest request, RecipientView recipient) {
        return generatePaymentReceiptPdf(request, recipient, PdfDetails.empty());
    }

    public byte[] generatePaymentReceiptPdf(
            NotificationRequest request, RecipientView recipient, PdfDetails details) {
        String ref = extractRef(request);
        return renderPdf(
                "REÇU DE PAIEMENT OFFICIEL",
                "Justificatif de transaction validée TicketFlow",
                ACCENT_EMERALD,
                request,
                recipient,
                details,
                ref,
                "PAYÉ / VALIDÉ",
                ACCENT_EMERALD,
                null
        );
    }

    private byte[] renderPdf(
            String title,
            String subtitle,
            Color accentColor,
            NotificationRequest request,
            RecipientView recipient,
            PdfDetails details,
            String reference,
            String statusLabel,
            Color statusColor,
            String qrContent) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Document document = new Document(PageSize.A4, 36, 36, 36, 48);
            PdfWriter writer = PdfWriter.getInstance(document, out);
            document.open();

            // 1. Dark branded header with TicketFlow logo
            PdfPTable header = new PdfPTable(2);
            header.setWidthPercentage(100);
            header.setWidths(new float[]{22f, 78f});

            PdfPCell logoCell = new PdfPCell();
            logoCell.setBackgroundColor(HEADER_DARK);
            logoCell.setBorder(Rectangle.NO_BORDER);
            logoCell.setPadding(16);
            logoCell.setVerticalAlignment(Element.ALIGN_MIDDLE);
            Image logo = loadLogo();
            if (logo != null) {
                logo.scaleToFit(95, 52);
                logoCell.addElement(logo);
            } else {
                Font brandFont = new Font(Font.HELVETICA, 18, Font.BOLD, ACCENT_GOLD);
                logoCell.addElement(new Phrase("TF", brandFont));
            }
            header.addCell(logoCell);

            PdfPCell titleCell = new PdfPCell();
            titleCell.setBackgroundColor(HEADER_DARK);
            titleCell.setBorder(Rectangle.NO_BORDER);
            titleCell.setPadding(16);
            titleCell.setVerticalAlignment(Element.ALIGN_MIDDLE);
            Font titleFont = new Font(Font.HELVETICA, 15, Font.BOLD, Color.WHITE);
            Font subFont = new Font(Font.HELVETICA, 9.5f, Font.NORMAL, ACCENT_GOLD);
            Paragraph pTitle = new Paragraph(title, titleFont);
            pTitle.setSpacingAfter(4);
            titleCell.addElement(pTitle);
            titleCell.addElement(new Paragraph(subtitle, subFont));
            header.addCell(titleCell);
            document.add(header);

            // 2. Colored accent bar
            PdfPTable accentBar = new PdfPTable(1);
            accentBar.setWidthPercentage(100);
            PdfPCell barCell = new PdfPCell(new Phrase(""));
            barCell.setFixedHeight(5f);
            barCell.setBackgroundColor(accentColor);
            barCell.setBorder(Rectangle.NO_BORDER);
            accentBar.addCell(barCell);
            accentBar.setSpacingAfter(16);
            document.add(accentBar);

            // 3. Structured colored details card
            PdfPTable card = new PdfPTable(2);
            card.setWidthPercentage(100);
            card.setWidths(new float[]{34f, 66f});
            card.setSpacingAfter(16);

            addCardRow(card, "Référence", reference, true);
            if (details.eventTitle() != null && !details.eventTitle().isBlank()) {
                addCardRow(card, "Événement", details.eventTitle(), true);
            }
            if (details.startsAt() != null) {
                addCardRow(card, "Date de l'événement", DATE_FMT.format(details.startsAt()), false);
            }
            if (details.city() != null && !details.city().isBlank()) {
                addCardRow(card, "Ville", details.city(), false);
            }
            if (details.venue() != null && !details.venue().isBlank()) {
                addCardRow(card, "Adresse / Lieu", details.venue(), false);
            }
            if (details.seatNo() != null) {
                addCardRow(card, "Place", "Place #" + details.seatNo(), true);
            }
            if (details.quantity() != null) {
                addCardRow(card, "Nombre de billets", details.quantity() + " billet(s)", false);
            }
            if (details.tierLabel() != null && !details.tierLabel().isBlank()) {
                Color tierColor = details.tierLabel().toUpperCase().contains("VIP") ? ACCENT_GOLD : ACCENT_VIOLET;
                addStatusRow(card, "Catégorie / Type", details.tierLabel().toUpperCase(), tierColor);
            }
            if (details.totalPrice() != null) {
                String cur = (details.currency() != null && !details.currency().isBlank()) ? details.currency() : "MAD";
                addCardRow(card, "Montant total", details.totalPrice().toPlainString() + " " + cur, true);
            }
            addCardRow(card, "Type d'opération", labelForEventType(request.getEventType()), false);
            addCardRow(card, "Titulaire (E-mail)", recipient != null ? safe(recipient.email()) : "-", false);
            addCardRow(card, "Identifiant client", "#" + request.getCustomerId(), false);
            addCardRow(card, "Date d'émission", DATE_FMT.format(request.getCreatedAt()), false);
            addStatusRow(card, "Statut", statusLabel, statusColor);
            document.add(card);

            // 4. Optional QR Code block for booking/ticket
            if (qrContent != null) {
                PdfPTable qrSection = new PdfPTable(2);
                qrSection.setWidthPercentage(100);
                qrSection.setWidths(new float[]{34f, 66f});
                qrSection.setSpacingAfter(18);

                byte[] qrBytes = generateQrPng(qrContent, 180);
                Image qrImage = Image.getInstance(qrBytes);
                qrImage.scaleToFit(135, 135);

                PdfPCell qrImgCell = new PdfPCell(qrImage);
                qrImgCell.setBackgroundColor(Color.WHITE);
                qrImgCell.setBorderColor(BORDER_LIGHT);
                qrImgCell.setBorderWidth(1.2f);
                qrImgCell.setPadding(10);
                qrImgCell.setHorizontalAlignment(Element.ALIGN_CENTER);
                qrImgCell.setVerticalAlignment(Element.ALIGN_MIDDLE);
                qrSection.addCell(qrImgCell);

                PdfPCell qrInfoCell = new PdfPCell();
                qrInfoCell.setBackgroundColor(CARD_BG);
                qrInfoCell.setBorderColor(BORDER_LIGHT);
                qrInfoCell.setBorderWidth(1.2f);
                qrInfoCell.setPadding(14);
                qrInfoCell.setVerticalAlignment(Element.ALIGN_MIDDLE);

                Font qrTitleFont = new Font(Font.HELVETICA, 12, Font.BOLD, ACCENT_VIOLET);
                Font qrTextFont = new Font(Font.HELVETICA, 9.5f, Font.NORMAL, TEXT_DARK);
                Font qrNoteFont = new Font(Font.HELVETICA, 8.5f, Font.ITALIC, TEXT_MUTED);

                Paragraph qp1 = new Paragraph("Code QR d'accès sécurisé", qrTitleFont);
                qp1.setSpacingAfter(6);
                qrInfoCell.addElement(qp1);

                Paragraph qp2 = new Paragraph(
                        "Présentez ce QR code à l'entrée de l'événement. "
                                + "Il permet à l'agent de contrôle de vérifier l'authenticité et la validité de votre billet.",
                        qrTextFont);
                qp2.setSpacingAfter(8);
                qrInfoCell.addElement(qp2);

                qrInfoCell.addElement(new Paragraph("Réf. événement : " + request.getEventId(), qrNoteFont));
                qrSection.addCell(qrInfoCell);

                document.add(qrSection);
            }

            // 5. Legal / summary note
            Font noteFont = new Font(Font.HELVETICA, 8.5f, Font.NORMAL, TEXT_MUTED);
            Paragraph note = new Paragraph(
                    "Document généré automatiquement par TicketFlow. Conservez ce justificatif pour toute réclamation ou contrôle.",
                    noteFont);
            note.setSpacingAfter(12);
            document.add(note);

            // 6. Draw vector "TF" signature + official circular stamp in bottom-right corner
            drawSignatureAndStamp(writer.getDirectContent());

            document.close();
            return out.toByteArray();
        } catch (DocumentException | IOException | WriterException ex) {
            throw new IllegalStateException("Failed to generate TicketFlow PDF", ex);
        }
    }

    private static void addCardRow(PdfPTable table, String label, String value, boolean highlight) {
        Font labelFont = new Font(Font.HELVETICA, 9.5f, Font.BOLD, TEXT_MUTED);
        Font valueFont = new Font(
                Font.HELVETICA, highlight ? 10.5f : 9.5f, highlight ? Font.BOLD : Font.NORMAL, TEXT_DARK);

        PdfPCell c1 = new PdfPCell(new Phrase(label, labelFont));
        c1.setBackgroundColor(CARD_BG);
        c1.setBorderColor(BORDER_LIGHT);
        c1.setPadding(9);
        table.addCell(c1);

        PdfPCell c2 = new PdfPCell(new Phrase(value, valueFont));
        c2.setBackgroundColor(Color.WHITE);
        c2.setBorderColor(BORDER_LIGHT);
        c2.setPadding(9);
        table.addCell(c2);
    }

    private static void addStatusRow(PdfPTable table, String label, String statusLabel, Color badgeColor) {
        Font labelFont = new Font(Font.HELVETICA, 9.5f, Font.BOLD, TEXT_MUTED);
        Font badgeFont = new Font(Font.HELVETICA, 9.5f, Font.BOLD, Color.WHITE);

        PdfPCell c1 = new PdfPCell(new Phrase(label, labelFont));
        c1.setBackgroundColor(CARD_BG);
        c1.setBorderColor(BORDER_LIGHT);
        c1.setPadding(9);
        table.addCell(c1);

        PdfPCell c2 = new PdfPCell(new Phrase(statusLabel, badgeFont));
        c2.setBackgroundColor(badgeColor);
        c2.setBorderColor(BORDER_LIGHT);
        c2.setPadding(9);
        table.addCell(c2);
    }

    /**
     * Draws a stylized "TF" monogram signature and a circular TicketFlow official stamp ("cachet").
     */
    private static void drawSignatureAndStamp(PdfContentByte cb) throws DocumentException, IOException {
        BaseFont bfBold = BaseFont.createFont(BaseFont.HELVETICA_BOLD, BaseFont.WINANSI, BaseFont.NOT_EMBEDDED);
        BaseFont bfRegular = BaseFont.createFont(BaseFont.HELVETICA, BaseFont.WINANSI, BaseFont.NOT_EMBEDDED);

        // Signature block (bottom right)
        float sigX = 355f;
        float sigY = 82f;

        cb.saveState();
        cb.setColorStroke(HEADER_DARK);
        cb.setLineWidth(1.8f);
        // Stylized "T" stroke
        cb.moveTo(sigX, sigY + 34);
        cb.lineTo(sigX + 34, sigY + 34);
        cb.moveTo(sigX + 17, sigY + 34);
        cb.curveTo(sigX + 15, sigY + 18, sigX + 12, sigY + 8, sigX + 19, sigY + 4);
        // Stylized "F" stroke + flourish
        cb.moveTo(sigX + 38, sigY + 30);
        cb.lineTo(sigX + 62, sigY + 32);
        cb.moveTo(sigX + 41, sigY + 30);
        cb.lineTo(sigX + 37, sigY + 6);
        cb.moveTo(sigX + 39, sigY + 19);
        cb.lineTo(sigX + 56, sigY + 20);
        // Underline flourish
        cb.setColorStroke(ACCENT_GOLD);
        cb.setLineWidth(1.2f);
        cb.moveTo(sigX - 4, sigY);
        cb.curveTo(sigX + 24, sigY - 6, sigX + 52, sigY + 5, sigX + 74, sigY + 1);
        cb.stroke();

        cb.beginText();
        cb.setFontAndSize(bfRegular, 8f);
        cb.setColorFill(TEXT_MUTED);
        cb.showTextAligned(Element.ALIGN_LEFT, "Signature autorisée : TF", sigX - 4, sigY - 14, 0);
        cb.endText();
        cb.restoreState();

        // Circular Official Stamp ("Cachet")
        float cx = 505f;
        float cy = 96f;
        float outerR = 40f;
        float innerR = 34f;

        cb.saveState();
        cb.setColorStroke(STAMP_COLOR);
        cb.setLineWidth(2.0f);
        cb.circle(cx, cy, outerR);
        cb.stroke();

        cb.setLineWidth(0.9f);
        cb.circle(cx, cy, innerR);
        cb.stroke();

        cb.setColorFill(STAMP_COLOR);
        cb.beginText();
        cb.setFontAndSize(bfBold, 14f);
        cb.showTextAligned(Element.ALIGN_CENTER, "TF", cx, cy - 3, 12f);
        cb.setFontAndSize(bfBold, 6.5f);
        cb.showTextAligned(Element.ALIGN_CENTER, "TICKETFLOW", cx, cy + 16, 12f);
        cb.showTextAligned(Element.ALIGN_CENTER, "OFFICIEL", cx, cy - 19, 12f);
        cb.endText();
        cb.restoreState();
    }

    private static byte[] generateQrPng(String content, int size) throws WriterException, IOException {
        QRCodeWriter writer = new QRCodeWriter();
        Map<EncodeHintType, Object> hints = Map.of(
                EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN, 1);
        BitMatrix matrix = writer.encode(content, BarcodeFormat.QR_CODE, size, size, hints);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            MatrixToImageWriter.writeToStream(matrix, "PNG", out);
            return out.toByteArray();
        }
    }

    private static Image loadLogo() {
        ClassPathResource resource = new ClassPathResource("assets/ticketflow-logo.png");
        if (!resource.exists()) {
            return null;
        }
        try (InputStream in = resource.getInputStream()) {
            return Image.getInstance(in.readAllBytes());
        } catch (IOException | DocumentException ex) {
            return null;
        }
    }

    private static String extractRef(NotificationRequest request) {
        if (request.getBody() != null) {
            Matcher matcher = REF_PATTERN.matcher(request.getBody());
            if (matcher.find()) {
                return matcher.group(1).trim();
            }
        }
        return request.getEventId().toString();
    }

    private static String labelForEventType(String eventType) {
        return switch (eventType) {
            case "TicketIssued" -> "Émission de billet";
            case "BookingConfirmed" -> "Confirmation de réservation";
            case "PaymentSucceeded" -> "Paiement validé";
            default -> safe(eventType);
        };
    }

    private static String safe(Object value) {
        return value == null ? "-" : value.toString();
    }
}
