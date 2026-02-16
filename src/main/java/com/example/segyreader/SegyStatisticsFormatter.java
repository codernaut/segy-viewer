package com.example.segyreader;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class SegyStatisticsFormatter {
    private static final String NEWLINE = System.lineSeparator();

    private SegyStatisticsFormatter() {
    }

    public static String format(Path path, SegyStatistics statistics) {
        StringBuilder builder = new StringBuilder();
        builder.append("SEG-Y file: ").append(path).append(NEWLINE);
        builder.append("Dimension: ").append(determineDimension(statistics)).append(NEWLINE);
        builder.append("Sample format: code ")
                .append(statistics.sampleFormatCode())
                .append(" (")
                .append(statistics.sampleFormatDescription())
                .append(")")
                .append(NEWLINE);
        builder.append("Traces parsed: ")
                .append(statistics.traceCount());
        if (statistics.invalidTraceCount() > 0) {
            builder.append(" (")
                    .append(statistics.invalidTraceCount())
                    .append(" missing Z metadata)");
        }
        if (statistics.truncated()) {
            builder.append(" [input truncated]");
        }
        builder.append(NEWLINE);

        builder.append("Horizontal unit: ")
                .append(statistics.horizontalUnit())
                .append(" (coordinate units: ")
                .append(statistics.coordinateUnits())
                .append(")")
                .append(NEWLINE);
        builder.append("Vertical unit: ")
                .append(statistics.verticalUnit())
                .append(NEWLINE);
        builder.append("Trace value units: ")
                .append(statistics.traceValueUnits())
                .append(NEWLINE);
        builder.append("CRS hint: ")
                .append(statistics.coordinateReferenceHint().orElse("n/a"))
                .append(NEWLINE)
                .append(NEWLINE);

        builder.append(formatLongSeries("Inline", statistics.inline())).append(NEWLINE);
        builder.append(formatLongSeries("Crossline", statistics.crossline())).append(NEWLINE);
        builder.append(formatDoubleSeries("X bounds", statistics.x(), statistics.horizontalUnit())).append(NEWLINE);
        builder.append(formatDoubleSeries("Y bounds", statistics.y(), statistics.horizontalUnit())).append(NEWLINE);

        for (String line : formatVertical(statistics.verticalRange())) {
            builder.append(line).append(NEWLINE);
        }

        return builder.toString();
    }

    private static String determineDimension(SegyStatistics statistics) {
        boolean inlineVaries = varies(statistics.inline());
        boolean crosslineVaries = varies(statistics.crossline());
        if (inlineVaries && crosslineVaries) {
            return "3D";
        }
        return "2D";
    }

    private static boolean varies(SegyStatistics.LongSeriesSummary summary) {
        if (!summary.present()) {
            return false;
        }
        if (summary.min().isEmpty() || summary.max().isEmpty()) {
            return false;
        }
        return summary.min().getAsLong() != summary.max().getAsLong();
    }

    private static String formatLongSeries(String label, SegyStatistics.LongSeriesSummary summary) {
        if (!summary.present()) {
            return label + ": not available";
        }
        long min = summary.min().orElse(0L);
        long max = summary.max().orElse(0L);
        StringBuilder sb = new StringBuilder();
        sb.append(label).append(": ").append(min).append(" to ").append(max);
        summary.increment().ifPresent(step -> sb.append(" (step ").append(step).append(")"));
        return sb.toString();
    }

    private static String formatDoubleSeries(String label, SegyStatistics.DoubleSeriesSummary summary, String unit) {
        if (!summary.present()) {
            return label + ": not available";
        }
        double min = summary.min().orElse(Double.NaN);
        double max = summary.max().orElse(Double.NaN);
        StringBuilder sb = new StringBuilder();
        sb.append(label)
                .append(": ")
                .append(formatDouble(min))
                .append(" to ")
                .append(formatDouble(max));
        if (unit != null && !unit.isBlank()) {
            sb.append(' ').append(unit);
        }
        summary.increment().ifPresent(step -> sb.append(" (step ").append(formatDouble(step)).append(")"));
        return sb.toString();
    }

    private static List<String> formatVertical(SegyStatistics.VerticalRange range) {
        List<String> lines = new ArrayList<>();
        if (!range.present()) {
            lines.add("Z range: not available");
            return lines;
        }
        double startSeconds = range.minStartSeconds().orElse(Double.NaN);
        double endSeconds = range.maxEndSeconds().orElse(Double.NaN);
        lines.add(String.format(Locale.ROOT, "Z range (s): %s to %s",
                formatDouble(startSeconds), formatDouble(endSeconds)));
        lines.add(String.format(Locale.ROOT, "Z range (ms): %s to %s",
                formatDouble(startSeconds * 1000.0), formatDouble(endSeconds * 1000.0)));

        if (range.minSampleIntervalSeconds().isPresent() || range.maxSampleIntervalSeconds().isPresent()) {
            double minInterval = range.minSampleIntervalSeconds().orElse(Double.NaN);
            double maxInterval = range.maxSampleIntervalSeconds().orElse(Double.NaN);
            if (!Double.isNaN(minInterval) && !Double.isNaN(maxInterval)) {
                double minMs = minInterval * 1000.0;
                double maxMs = maxInterval * 1000.0;
                if (Math.abs(minMs - maxMs) < 1e-9) {
                    lines.add(String.format(Locale.ROOT, "Sample interval: %s ms", formatDouble(minMs)));
                } else {
                    lines.add(String.format(Locale.ROOT, "Sample interval: %s to %s ms",
                            formatDouble(minMs), formatDouble(maxMs)));
                }
            }
        }
        return lines;
    }

    private static String formatDouble(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return "n/a";
        }
        double abs = Math.abs(value);
        if (abs >= 1_000_000) {
            return String.format(Locale.ROOT, "%,.0f", value);
        }
        if (abs >= 1_000) {
            return String.format(Locale.ROOT, "%,.3f", value);
        }
        if (abs >= 1) {
            return String.format(Locale.ROOT, "%.3f", value);
        }
        if (abs >= 1e-3) {
            return String.format(Locale.ROOT, "%.6f", value);
        }
        return String.format(Locale.ROOT, "%.9f", value);
    }
}
