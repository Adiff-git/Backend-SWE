package com.example.demo.order.service.impl;

import com.example.demo.catalog.dto.response.SellingPrice;
import com.example.demo.order.dto.response.AdminSalesStatistics;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import org.springframework.stereotype.Component;

/** Renders {@link AdminSalesStatistics} as UTF-8 CSV with BOM and spreadsheet formula neutralization. */
@Component
public class AdminSalesCsvExporter {
    private static final String UTF8_BOM = "\uFEFF";
    private static final java.util.regex.Pattern SAFE_NUMERIC_LITERAL =
            java.util.regex.Pattern.compile("^-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?$");

    public byte[] export(AdminSalesStatistics stats) {
        StringBuilder sb = new StringBuilder(4096);
        sb.append(UTF8_BOM);

        // Section 1: Summary
        sb.append("Section,Metric,Value,Currency_Or_Unit\n");
        row(sb, "Summary", "Period From", stats.period().from().toString(), stats.period().timezone());
        row(sb, "Summary", "Period To", stats.period().to().toString(), stats.period().timezone());
        row(sb, "Summary", "As Of", stats.asOf().toString(), "UTC");
        var s = stats.summary();
        row(sb, "Summary", "Orders Placed", String.valueOf(s.ordersPlaced()), "orders");
        row(sb, "Summary", "Completed Orders", String.valueOf(s.completedOrders()), "orders");
        row(sb, "Summary", "Cancelled Orders", String.valueOf(s.cancelledOrders()), "orders");
        row(sb, "Summary", "Completed Units Sold", s.completedUnitsSold().toString(), "units");
        row(sb, "Summary", "Gross Merchandise Value", money(s.grossMerchandiseValue()), "VND");
        row(sb, "Summary", "Voucher Discount Total", money(s.voucherDiscountTotal()), "VND");
        row(sb, "Summary", "Shipping Fee Total", money(s.shippingFeeTotal()), "VND");
        row(sb, "Summary", "Net Revenue (Ex-Shipping)", money(s.netRevenue()), "VND");
        row(sb, "Summary", "Completed Order Value (Incl-Shipping)", money(s.completedOrderValue()), "VND");
        row(sb, "Summary", "Net Revenue After Refunds", money(s.netRevenueAfterRefunds()), "VND");
        row(sb, "Summary", "Average Order Value (AOV)", s.averageOrderValue() == null ? "N/A" : money(s.averageOrderValue()), "VND");
        row(sb, "Summary", "Points Redeemed Revenue", money(s.pointsRedeemedRevenue()), "VND");
        row(sb, "Summary", "Cash Revenue", money(s.cashRevenue()), "VND");

        // Section 2: Refund Summary
        var r = stats.refundSummary();
        row(sb, "Refunds", "Order Refunds Count", String.valueOf(r.orderRefundCount()), "entries");
        row(sb, "Refunds", "Order Refunds Amount", money(r.orderRefundAmount()), "VND");
        row(sb, "Refunds", "Payment Recovery Credits Count", String.valueOf(r.paymentCreditCount()), "entries");
        row(sb, "Refunds", "Payment Recovery Credits Amount", money(r.paymentCreditAmount()), "VND");
        row(sb, "Refunds", "Cash Out Count", String.valueOf(r.cashOutCount()), "entries");
        row(sb, "Refunds", "Cash Out Amount", money(r.cashOutAmount()), "VND");

        // Section 3: Period Comparison
        if (stats.comparison() != null) {
            var g = stats.comparison().growthPct();
            row(sb, "Comparison", "Net Revenue Growth", pct(g.netRevenuePct()), "%");
            row(sb, "Comparison", "Completed Orders Growth", pct(g.completedOrdersPct()), "%");
            row(sb, "Comparison", "Orders Placed Growth", pct(g.ordersPlacedPct()), "%");
            row(sb, "Comparison", "Cancelled Orders Growth", pct(g.cancelledOrdersPct()), "%");
            row(sb, "Comparison", "Units Sold Growth", pct(g.completedUnitsSoldPct()), "%");
            row(sb, "Comparison", "AOV Growth", pct(g.averageOrderValuePct()), "%");
        }

        // Section 4: Order Status Breakdown
        sb.append("\nOrder Status,Order Count,Payable Total (VND),Net Merchandise Total (VND)\n");
        for (var st : stats.statusBreakdown()) {
            row(sb, st.status().name(), String.valueOf(st.orderCount()),
                    money(st.payableTotal()), money(st.netMerchandiseTotal()));
        }

        // Section 5: Payment Method Breakdown
        sb.append("\nPayment Method,Completed Orders,Net Revenue (VND),Completed Order Value (VND)\n");
        for (var pm : stats.paymentBreakdown()) {
            row(sb, pm.methodCode(), String.valueOf(pm.completedOrders()),
                    money(pm.netRevenue()), money(pm.completedOrderValue()));
        }

        // Section 6: Daily Sales Trend
        sb.append("\nDate,Completed Orders,Net Revenue (VND),Completed Order Value (VND),Units Sold\n");
        for (var day : stats.dailyTrend()) {
            row5(sb, day.date().toString(), String.valueOf(day.completedOrders()),
                    money(day.netRevenue()), money(day.completedOrderValue()), day.unitsSold().toString());
        }

        // Section 7: Top Selling Products
        sb.append("\nProduct ID,Product Name,SKU,Status,Units Sold,Merchandise Sales (VND),Revenue Contribution (%)\n");
        for (var p : stats.topProducts().items()) {
            sb.append(cell(p.productId().toString())).append(',')
                    .append(cell(p.productNameSnapshot())).append(',')
                    .append(cell(p.primarySku())).append(',')
                    .append(cell(p.status())).append(',')
                    .append(cell(p.unitsSold().toString())).append(',')
                    .append(cell(money(p.merchandiseSalesValue()))).append(',')
                    .append(cell(pct(p.revenueContributionPct()))).append('\n');
        }

        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void row(StringBuilder sb, String c1, String c2, String c3, String c4) {
        sb.append(cell(c1)).append(',').append(cell(c2)).append(',')
                .append(cell(c3)).append(',').append(cell(c4)).append('\n');
    }

    private static void row5(StringBuilder sb, String c1, String c2, String c3, String c4, String c5) {
        sb.append(cell(c1)).append(',').append(cell(c2)).append(',')
                .append(cell(c3)).append(',').append(cell(c4)).append(',').append(cell(c5)).append('\n');
    }

    private static String money(SellingPrice price) {
        return price == null ? "0" : price.getAmount().toString();
    }

    private static String pct(BigDecimal value) {
        return value == null ? "N/A" : value.toPlainString();
    }

    static String cell(String raw) {
        if (raw == null) return "";
        String safe = raw;
        if (!safe.isEmpty() && !SAFE_NUMERIC_LITERAL.matcher(safe).matches()) {
            char first = safe.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                safe = "'" + safe;
            }
        }
        boolean needsQuotes = safe.indexOf(',') >= 0 || safe.indexOf('"') >= 0
                || safe.indexOf('\n') >= 0 || safe.indexOf('\r') >= 0;
        if (!needsQuotes) return safe;
        return "\"" + safe.replace("\"", "\"\"") + "\"";
    }
}
