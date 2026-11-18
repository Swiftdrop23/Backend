package swiftdrop.backend.tracking;

import com.lowagie.text.Chunk;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import swiftdrop.backend.tracking.TrackingQueryService.ParcelDetails;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Builds the customer receipt PDF. Same fields as the Receipt page so both always agree. */
public class ReceiptPdfRenderer {
    private static final Color INK = new Color(0x1b, 0x21, 0x33);
    private static final Color MUTED = new Color(0x5b, 0x62, 0x75);
    private static final Color LINE = new Color(0xe6, 0xe9, 0xf2);
    private static final Color ORANGE = new Color(0xf9, 0x73, 0x16);

    private final Clock clock;
    private final DateTimeFormatter dateFormat;
    private final DateTimeFormatter dateTimeFormat;

    public ReceiptPdfRenderer(Clock clock, ZoneId zone) {
        this.clock = clock;
        this.dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH).withZone(zone);
        this.dateTimeFormat = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm z", Locale.ENGLISH).withZone(zone);
    }

    public byte[] render(ParcelDetails parcel) {
        var out = new ByteArrayOutputStream();
        var document = new Document(PageSize.A4, 56, 56, 56, 56);
        try {
            PdfWriter.getInstance(document, out);
            document.addTitle("SwiftDrop receipt " + parcel.trackingNumber());
            document.addCreator("SwiftDrop");
            document.open();

            Font brand = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 24, ORANGE);
            Font heading = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 16, INK);
            Font small = FontFactory.getFont(FontFactory.HELVETICA, 10, MUTED);

            document.add(new Paragraph("SwiftDrop", brand));
            Paragraph title = new Paragraph("Delivery receipt", heading);
            title.setSpacingBefore(6);
            document.add(title);
            Paragraph issued = new Paragraph("Issued " + dateTimeFormat.format(clock.instant()), small);
            issued.setSpacingAfter(20);
            document.add(issued);

            PdfPTable table = new PdfPTable(new float[]{1f, 1.6f});
            table.setWidthPercentage(100);
            row(table, "Tracking number", parcel.trackingNumber(), true);
            row(table, "Status", label(parcel.status()), false);
            row(table, "Date", parcel.createdAt() == null ? "-" : dateFormat.format(parcel.createdAt()), false);
            row(table, "From", parcel.from(), false);
            row(table, "To", parcel.to(), false);
            row(table, "Recipient", parcel.recipientName(), false);
            row(table, "Weight", weight(parcel.weightKg()), false);
            row(table, "Total paid", money(parcel.feeAmount(), parcel.feeCurrency()), true);
            document.add(table);

            Paragraph thanks = new Paragraph("Thank you for shipping with SwiftDrop.", small);
            thanks.setSpacingBefore(24);
            document.add(thanks);
            Paragraph track = new Paragraph();
            track.add(new Chunk("Track this parcel any time with tracking number ", small));
            track.add(new Chunk(parcel.trackingNumber(), FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10, MUTED)));
            track.add(new Chunk(".", small));
            document.add(track);
        } catch (DocumentException e) {
            throw new IllegalStateException("Receipt could not be generated", e);
        } finally {
            if (document.isOpen()) document.close();
        }
        return out.toByteArray();
    }

    private static void row(PdfPTable table, String label, String value, boolean strong) {
        Font labelFont = FontFactory.getFont(FontFactory.HELVETICA, 11, MUTED);
        Font valueFont = FontFactory.getFont(strong ? FontFactory.HELVETICA_BOLD : FontFactory.HELVETICA, 12, INK);
        table.addCell(cell(new Phrase(label, labelFont), Element.ALIGN_LEFT));
        table.addCell(cell(new Phrase(value == null || value.isBlank() ? "-" : value, valueFont), Element.ALIGN_RIGHT));
    }

    private static PdfPCell cell(Phrase phrase, int align) {
        PdfPCell cell = new PdfPCell(phrase);
        cell.setBorder(Rectangle.BOTTOM);
        cell.setBorderColor(LINE);
        cell.setPaddingTop(10);
        cell.setPaddingBottom(10);
        cell.setHorizontalAlignment(align);
        return cell;
    }

    static String money(BigDecimal amount, String currency) {
        String code = currency == null || currency.isBlank() ? "LKR" : currency;
        if (amount == null) return code + " -";
        return code + " " + String.format(Locale.ENGLISH, "%,.2f", amount.setScale(2, RoundingMode.HALF_UP));
    }

    static String weight(BigDecimal kg) {
        return kg == null ? "-" : kg.stripTrailingZeros().toPlainString() + " kg";
    }

    static String label(String status) {
        if (status == null) return "-";
        String words = status.replace('_', ' ').toLowerCase(Locale.ENGLISH);
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }
}
