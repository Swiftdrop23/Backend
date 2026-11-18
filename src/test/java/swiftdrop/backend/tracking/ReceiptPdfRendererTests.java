package swiftdrop.backend.tracking;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import swiftdrop.backend.tracking.TrackingQueryService.ParcelDetails;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Receipt generation test: the PDF is valid and contains the receipt fields. */
class ReceiptPdfRendererTests {
    private final ReceiptPdfRenderer renderer = new ReceiptPdfRenderer(
            Clock.fixed(Instant.parse("2026-11-11T10:00:00Z"), ZoneId.of("UTC")), ZoneId.of("Asia/Colombo"));

    private static ParcelDetails parcel(BigDecimal fee, String recipient) {
        return new ParcelDetails("SD-000099", "DELIVERED", Instant.parse("2026-10-20T06:30:00Z"), "Colombo 03", "Galle",
                recipient, new BigDecimal("2.000"), fee, "LKR", List.of());
    }

    private static String text(byte[] pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            assertEquals(1, doc.getNumberOfPages());
            assertEquals("SwiftDrop receipt SD-000099", doc.getDocumentInformation().getTitle());
            return new PDFTextStripper().getText(doc);
        }
    }

    @Test void receiptContainsAllFields() throws Exception {
        byte[] pdf = renderer.render(parcel(new BigDecimal("1250.5"), "Kamala S."));

        assertEquals("%PDF", new String(pdf, 0, 4));
        String text = text(pdf);
        for (String expected : List.of("SwiftDrop", "Delivery receipt", "SD-000099", "Delivered", "20 Oct 2026",
                "Colombo 03", "Galle", "Kamala S.", "2 kg", "LKR 1,250.50", "Issued 11 Nov 2026, 15:30")) {
            assertTrue(text.contains(expected), () -> "Missing '" + expected + "' in:\n" + text);
        }
    }

    @Test void missingValuesShowADashInsteadOfFailing() throws Exception {
        String text = text(renderer.render(parcel(null, " ")));
        assertTrue(text.contains("LKR -"), text);
        assertTrue(text.contains("Recipient"), text);
    }

    @Test void formattingHelpers() {
        assertEquals("LKR 850.00", ReceiptPdfRenderer.money(new BigDecimal("850"), "LKR"));
        assertEquals("USD 2.89", ReceiptPdfRenderer.money(new BigDecimal("2.885"), "USD"));
        assertEquals("0.75 kg", ReceiptPdfRenderer.weight(new BigDecimal("0.750")));
        assertEquals("Out for delivery", ReceiptPdfRenderer.label("OUT_FOR_DELIVERY"));
    }
}
