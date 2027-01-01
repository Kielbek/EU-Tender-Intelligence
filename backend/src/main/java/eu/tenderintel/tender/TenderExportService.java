package eu.tenderintel.tender;

import eu.tenderintel.tender.TenderDtos.TenderSummary;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Service;

/**
 * CSV (RFC 4180, UTF-8 with BOM for Excel) and XLSX exports of search results. Cells that a spreadsheet could
 * interpret as a formula are neutralised (CSV/formula injection); XLSX cells are always written as text or numbers.
 */
@Service
public class TenderExportService {

    public static final int MAX_ROWS = 5_000;

    private final MessageSource messages;

    public TenderExportService(MessageSource messages) {
        this.messages = messages;
    }

    record Column(String key, String en, Function<TenderSummary, Object> value) {
    }

    static final List<Column> COLUMNS = List.of(
            new Column("title", "Title", TenderSummary::title),
            new Column("country", "Country", TenderSummary::countryCode),
            new Column("city", "City", TenderSummary::city),
            new Column("authority", "Contracting authority", TenderSummary::authorityName),
            new Column("cpv", "CPV", TenderSummary::mainCpv),
            new Column("cpvLabel", "CPV description", TenderSummary::mainCpvLabel),
            new Column("contractType", "Contract type", TenderSummary::contractType),
            new Column("procedure", "Procedure", TenderSummary::procedureType),
            new Column("value", "Estimated value", TenderSummary::estimatedValue),
            new Column("currency", "Currency", TenderSummary::currency),
            new Column("valueEur", "Value (EUR)", TenderSummary::estimatedValueEur),
            new Column("published", "Published (UTC)", TenderSummary::publishedAt),
            new Column("deadline", "Submission deadline (UTC)", TenderSummary::submissionDeadline),
            new Column("status", "Status", TenderSummary::status),
            new Column("notice", "Notice", TenderSummary::originalUrl),
            new Column("id", "ID", t -> t.id().toString()));

    public void writeCsv(List<TenderSummary> rows, String lang, OutputStream out) throws IOException {
        Writer w = new OutputStreamWriter(out, StandardCharsets.UTF_8);
        w.write('﻿');
        w.write(String.join(",", COLUMNS.stream().map(c -> csv(header(c, lang))).toList()));
        w.write("\r\n");
        for (TenderSummary t : rows) {
            w.write(String.join(",", COLUMNS.stream().map(c -> csv(text(c.value().apply(t)))).toList()));
            w.write("\r\n");
        }
        w.flush();
    }

    public void writeXlsx(List<TenderSummary> rows, String lang, OutputStream out) throws IOException {
        Workbook wb = new Workbook(out, "EU Tender Intelligence", "1.0");
        Worksheet ws = wb.newWorksheet(messages.getMessage("export.sheet", null, "Tenders", Locale.forLanguageTag(lang)));
        for (int c = 0; c < COLUMNS.size(); c++) {
            ws.value(0, c, header(COLUMNS.get(c), lang));
            ws.style(0, c).bold().fillColor("DCE6F2").set();
        }
        for (int r = 0; r < rows.size(); r++) {
            for (int c = 0; c < COLUMNS.size(); c++) {
                Object v = COLUMNS.get(c).value().apply(rows.get(r));
                if (v instanceof BigDecimal n) {
                    ws.value(r + 1, c, n);
                    ws.style(r + 1, c).format("#,##0.00").set();
                } else if (v != null) {
                    ws.value(r + 1, c, text(v));
                }
            }
        }
        ws.freezePane(0, 1);
        ws.width(0, 60);
        ws.width(3, 40);
        ws.width(5, 40);
        wb.finish();
    }

    private String header(Column c, String lang) {
        return messages.getMessage("export.col." + c.key(), null, c.en(), Locale.forLanguageTag(lang));
    }

    private static String text(Object v) {
        if (v == null) {
            return "";
        }
        if (v instanceof Instant i) {
            return i.atOffset(ZoneOffset.UTC).toLocalDateTime().toString().replace('T', ' ');
        }
        if (v instanceof BigDecimal b) {
            return b.toPlainString();
        }
        return v.toString();
    }

    /** RFC 4180 quoting plus neutralisation of spreadsheet formulas (=, +, -, @, tab, CR). */
    static String csv(String value) {
        String v = value == null ? "" : value;
        if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0 && !v.matches("-?\\d+(\\.\\d+)?")) {
            v = "'" + v;
        }
        if (v.contains(",") || v.contains("\"") || v.contains("\n") || v.contains("\r") || v.startsWith("'")) {
            v = "\"" + v.replace("\"", "\"\"") + "\"";
        }
        return v;
    }
}
