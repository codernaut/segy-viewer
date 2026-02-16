package com.example.segyreader;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeSet;

public final class SegyFileReader {
    private static final int TEXTUAL_HEADER_BYTES = 3200;
    private static final int BINARY_HEADER_BYTES = 400;
    private static final int TRACE_HEADER_BYTES = 240;

    private static final int TRACE_COORDINATE_SCALAR_OFFSET = 70;
    private static final int TRACE_COORDINATE_UNITS_OFFSET = 88;
    private static final int TRACE_SOURCE_X_OFFSET = 72;
    private static final int TRACE_SOURCE_Y_OFFSET = 76;
    private static final int TRACE_GROUP_X_OFFSET = 80;
    private static final int TRACE_GROUP_Y_OFFSET = 84;
    private static final int TRACE_INLINE_OFFSET = 188;
    private static final int TRACE_CROSSLINE_OFFSET = 192;
    private static final int TRACE_DELAY_OFFSET = 108;
    private static final int TRACE_SAMPLE_COUNT_OFFSET = 114;
    private static final int TRACE_SAMPLE_INTERVAL_OFFSET = 116;
    private static final int TRACE_VALUE_MEASUREMENT_UNIT_OFFSET = 202;

    private static final int BINARY_MEASUREMENT_SYSTEM_OFFSET = 52;
    private static final int BINARY_SAMPLE_FORMAT_CODE_OFFSET = 24;
    private static final int BINARY_EXTENDED_HEADER_COUNT_OFFSET = 304;

    private static final Charset EBCDIC_CHARSET = Charset.forName("Cp037");

    public SegyStatistics analyze(Path path) throws IOException {
        return analyze(path, false).statistics();
    }

    public SegyAnalysis analyzeWithVolume(Path path) throws IOException {
        return analyze(path, true);
    }

    public SegyAnalysis analyze(Path path, boolean buildVolume) throws IOException {
        try (SeekableByteChannel channel = Files.newByteChannel(path, StandardOpenOption.READ)) {
            if (channel.size() < TEXTUAL_HEADER_BYTES + BINARY_HEADER_BYTES) {
                throw new IOException("SEG-Y file is too small to contain mandatory headers");
            }

            byte[] textualHeaderBytes = new byte[TEXTUAL_HEADER_BYTES];
            readFully(channel, ByteBuffer.wrap(textualHeaderBytes), "textual header");
            String textualHeader = decodeTextualHeader(textualHeaderBytes);

            ByteBuffer binaryHeader = ByteBuffer.allocate(BINARY_HEADER_BYTES).order(ByteOrder.BIG_ENDIAN);
            readFully(channel, binaryHeader, "binary header");
            binaryHeader.flip();

            int sampleFormatCode = getUnsignedShort(binaryHeader, BINARY_SAMPLE_FORMAT_CODE_OFFSET);
            int bytesPerSample = bytesPerSample(sampleFormatCode);

            int measurementSystemCode = getUnsignedShort(binaryHeader, BINARY_MEASUREMENT_SYSTEM_OFFSET);
            String horizontalUnit = describeMeasurementSystem(measurementSystemCode);

            int extendedHeaders = getUnsignedShort(binaryHeader, BINARY_EXTENDED_HEADER_COUNT_OFFSET);
            long traceDataOffset = TEXTUAL_HEADER_BYTES + BINARY_HEADER_BYTES + (long) extendedHeaders * TEXTUAL_HEADER_BYTES;
            if (traceDataOffset > channel.size()) {
                traceDataOffset = TEXTUAL_HEADER_BYTES + BINARY_HEADER_BYTES;
            }
            channel.position(traceDataOffset);

            StatsAccumulator stats = new StatsAccumulator(horizontalUnit, sampleFormatCode, textualHeader);
            TraceDirectoryBuilder directoryBuilder = buildVolume ? new TraceDirectoryBuilder(bytesPerSample) : null;

            ByteBuffer traceHeader = ByteBuffer.allocate(TRACE_HEADER_BYTES).order(ByteOrder.BIG_ENDIAN);
            while (true) {
                traceHeader.clear();
                int headerBytesRead = readChunk(channel, traceHeader);
                if (headerBytesRead == -1) {
                    break;
                }
                if (headerBytesRead < TRACE_HEADER_BYTES) {
                    stats.markTruncated();
                    break;
                }
                traceHeader.flip();

                int sampleCount = getUnsignedShort(traceHeader, TRACE_SAMPLE_COUNT_OFFSET);
                int sampleIntervalMicros = getUnsignedShort(traceHeader, TRACE_SAMPLE_INTERVAL_OFFSET);
                int delayMilliseconds = traceHeader.getShort(TRACE_DELAY_OFFSET);
                int inlineNumber = traceHeader.getInt(TRACE_INLINE_OFFSET);
                int crosslineNumber = traceHeader.getInt(TRACE_CROSSLINE_OFFSET);
                short coordinateScalarRaw = traceHeader.getShort(TRACE_COORDINATE_SCALAR_OFFSET);
                int coordinateUnitsCode = getUnsignedShort(traceHeader, TRACE_COORDINATE_UNITS_OFFSET);
                short traceValueUnitCode = traceHeader.getShort(TRACE_VALUE_MEASUREMENT_UNIT_OFFSET);
                int groupX = traceHeader.getInt(TRACE_GROUP_X_OFFSET);
                int groupY = traceHeader.getInt(TRACE_GROUP_Y_OFFSET);
                int sourceX = traceHeader.getInt(TRACE_SOURCE_X_OFFSET);
                int sourceY = traceHeader.getInt(TRACE_SOURCE_Y_OFFSET);

                double coordinateScale = computeCoordinateScale(coordinateScalarRaw);
                double x = selectCoordinate(groupX, sourceX, coordinateScale);
                double y = selectCoordinate(groupY, sourceY, coordinateScale);

                stats.recordTrace(inlineNumber, crosslineNumber, coordinateUnitsCode, traceValueUnitCode,
                        x, y, delayMilliseconds, sampleIntervalMicros, sampleCount);

                if (directoryBuilder != null) {
                    long dataOffset = channel.position();
                    directoryBuilder.recordTrace(inlineNumber, crosslineNumber, dataOffset,
                        sampleCount, delayMilliseconds, sampleIntervalMicros);
                }

                long bytesToSkip = Math.max(0L, (long) sampleCount * bytesPerSample);
                if (!skipFully(channel, bytesToSkip)) {
                    stats.markTruncated();
                    break;
                }
            }

            SegyStatistics statistics = stats.build();
            SegyVolume volume = null;
            if (directoryBuilder != null) {
                volume = directoryBuilder.build(path, sampleFormatCode);
            }
            return new SegyAnalysis(statistics, volume);
        }
    }

    private static void readFully(SeekableByteChannel channel, ByteBuffer buffer, String section) throws IOException {
        while (buffer.hasRemaining()) {
            int read = channel.read(buffer);
            if (read == -1) {
                throw new IOException("Unexpected end of file while reading " + section);
            }
        }
    }

    private static int readChunk(SeekableByteChannel channel, ByteBuffer buffer) throws IOException {
        int total = 0;
        while (buffer.hasRemaining()) {
            int read = channel.read(buffer);
            if (read == -1) {
                return total == 0 ? -1 : total;
            }
            total += read;
        }
        return total;
    }

    private static boolean skipFully(SeekableByteChannel channel, long bytes) throws IOException {
        if (bytes <= 0) {
            return true;
        }
        long current = channel.position();
        long target = current + bytes;
        long size = channel.size();
        if (target > size) {
            channel.position(size);
            return false;
        }
        channel.position(target);
        return true;
    }

    private static double computeCoordinateScale(short scalar) {
        if (scalar == 0) {
            return 1.0d;
        }
        if (scalar > 0) {
            return scalar;
        }
        return 1.0d / Math.abs((double) scalar);
    }

    private static double selectCoordinate(int preferred, int fallback, double scale) {
        int raw = preferred != 0 ? preferred : fallback;
        if (raw == 0) {
            return Double.NaN;
        }
        return raw * scale;
    }

    private static int getUnsignedShort(ByteBuffer buffer, int offset) {
        return Short.toUnsignedInt(buffer.getShort(offset));
    }

    private static int bytesPerSample(int sampleFormatCode) throws IOException {
        return switch (sampleFormatCode) {
            case 1, 2, 4, 5, 9, 10, 11, 12, 15 -> 4;
            case 3, 13 -> 2;
            case 6, 14 -> 8;
            case 7 -> 3;
            case 8 -> 1;
            default -> throw new IOException("Unsupported data sample format code: " + sampleFormatCode);
        };
    }

    private static String describeMeasurementSystem(int measurementSystemCode) {
        return switch (measurementSystemCode) {
            case 1 -> "meters";
            case 2 -> "feet";
            default -> "unspecified";
        };
    }

    private static String decodeTextualHeader(byte[] header) {
        Charset charset = isLikelyAscii(header) ? StandardCharsets.US_ASCII : EBCDIC_CHARSET;
        return new String(header, charset);
    }

    private static boolean isLikelyAscii(byte[] header) {
        for (byte value : header) {
            int unsigned = Byte.toUnsignedInt(value);
            if (unsigned == 0) {
                continue;
            }
            if (unsigned < 0x09)
                return false;
            if (unsigned > 0x0D && unsigned < 0x20)
                return false;
            if (unsigned > 0x7E)
                return false;
        }
        return true;
    }

    private static Optional<String> findCrsHint(String textualHeader) {
        List<String> lines = splitTextualHeader(textualHeader);
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String upper = trimmed.toUpperCase(Locale.ROOT);
            if (upper.contains("CRS") || upper.contains("EPSG") || upper.contains("UTM") || upper.contains("PROJ")) {
                return Optional.of(trimmed);
            }
        }
        return Optional.empty();
    }

    private static List<String> splitTextualHeader(String textualHeader) {
        List<String> lines = new ArrayList<>(40);
        int length = textualHeader.length();
        int step = 80;
        for (int i = 0; i < length; i += step) {
            int end = Math.min(length, i + step);
            lines.add(textualHeader.substring(i, end));
        }
        return lines;
    }

    private static String describeCoordinateUnits(String horizontalUnit, Set<Integer> codes) {
        if (codes.isEmpty()) {
            return horizontalUnit;
        }
        if (codes.size() == 1) {
            return describeCoordinateUnit(horizontalUnit, codes.iterator().next());
        }
        List<String> descriptions = new ArrayList<>(codes.size());
        for (Integer code : codes) {
            descriptions.add(describeCoordinateUnit(horizontalUnit, code));
        }
        return String.join(", ", descriptions);
    }

    private static String describeCoordinateUnit(String horizontalUnit, int code) {
        return switch (code) {
            case 0 -> "unspecified";
            case 1 -> horizontalUnit;
            case 2 -> "arc-seconds";
            case 3 -> "decimal degrees";
            case 4 -> "degrees";
            default -> "code " + code;
        };
    }

    private static String describeTraceValueUnits(Set<Short> codes) {
        if (codes.isEmpty()) {
            return "unspecified";
        }
        if (codes.size() == 1) {
            return traceValueUnitsLabel(codes.iterator().next());
        }
        List<String> labels = new ArrayList<>(codes.size());
        for (Short code : codes) {
            labels.add(traceValueUnitsLabel(code));
        }
        return String.join(", ", labels);
    }

    private static String traceValueUnitsLabel(short code) {
        int unsigned = Short.toUnsignedInt(code);
        return switch (unsigned) {
            case 0, 1 -> "unspecified";
            case 2 -> "other";
            case 3 -> "pascals";
            case 4 -> "volts";
            case 5 -> "amperes";
            case 6 -> "ohms";
            case 7 -> "watts";
            case 8 -> "j/m^3";
            case 9 -> "j/m^2";
            default -> "code " + unsigned;
        };
    }

    private static String describeSampleFormat(int code) {
        return switch (code) {
            case 1 -> "4-byte IBM floating point";
            case 2 -> "4-byte signed integer";
            case 3 -> "2-byte signed integer";
            case 4 -> "4-byte fixed-point with gain";
            case 5 -> "4-byte IEEE floating point";
            case 6 -> "8-byte IEEE floating point";
            case 7 -> "3-byte signed integer";
            case 8 -> "1-byte signed integer";
            default -> "format code " + code;
        };
    }

    private static final class TraceDirectoryBuilder {
        private final int bytesPerSample;
        private final Map<Integer, Map<Integer, SegyVolume.TraceEntry>> tracesByInline = new LinkedHashMap<>();
        private final Map<Integer, Map<Integer, SegyVolume.TraceEntry>> tracesByCrossline = new LinkedHashMap<>();
        private final TreeSet<Integer> inlineValues = new TreeSet<>();
        private final TreeSet<Integer> crosslineValues = new TreeSet<>();
        private int maxSampleCount;
        private double defaultSampleIntervalSeconds = Double.NaN;
        private double minDelaySeconds = Double.NaN;

        private TraceDirectoryBuilder(int bytesPerSample) {
            this.bytesPerSample = bytesPerSample;
        }

        private void recordTrace(int inline,
                                 int crossline,
                                 long dataOffset,
                                 int sampleCount,
                                 int delayMilliseconds,
                                 int sampleIntervalMicros) {
            double delaySeconds = delayMilliseconds / 1000.0d;
            double sampleIntervalSeconds = sampleIntervalMicros > 0 ? sampleIntervalMicros / 1_000_000.0d : Double.NaN;
            SegyVolume.TraceEntry entry = new SegyVolume.TraceEntry(inline, crossline, dataOffset, sampleCount,
                    delaySeconds, sampleIntervalSeconds);
            tracesByInline.computeIfAbsent(inline, key -> new LinkedHashMap<>()).put(crossline, entry);
            tracesByCrossline.computeIfAbsent(crossline, key -> new LinkedHashMap<>()).put(inline, entry);
            inlineValues.add(inline);
            crosslineValues.add(crossline);
            if (sampleCount > maxSampleCount) {
                maxSampleCount = sampleCount;
            }
            if (!Double.isNaN(sampleIntervalSeconds) && sampleIntervalSeconds > 0) {
                if (Double.isNaN(defaultSampleIntervalSeconds) || sampleIntervalSeconds < defaultSampleIntervalSeconds) {
                    defaultSampleIntervalSeconds = sampleIntervalSeconds;
                }
            }
            if (Double.isNaN(minDelaySeconds) || delaySeconds < minDelaySeconds) {
                minDelaySeconds = delaySeconds;
            }
        }

        private SegyVolume build(Path path, int sampleFormatCode) {
            List<Integer> inlineList = new ArrayList<>(inlineValues);
            List<Integer> crosslineList = new ArrayList<>(crosslineValues);
            return SegyVolume.build(path,
                    sampleFormatCode,
                    bytesPerSample,
                    tracesByInline,
                    tracesByCrossline,
                    inlineList,
                    crosslineList,
                    maxSampleCount,
                    Double.isNaN(defaultSampleIntervalSeconds) ? Double.NaN : defaultSampleIntervalSeconds,
                    Double.isNaN(minDelaySeconds) ? 0.0d : minDelaySeconds);
        }
    }

    private static final class StatsAccumulator {
        private final LongSeriesStats inlineStats = new LongSeriesStats();
        private final LongSeriesStats crosslineStats = new LongSeriesStats();
        private final DoubleSeriesStats xStats = new DoubleSeriesStats();
        private final DoubleSeriesStats yStats = new DoubleSeriesStats();
        private final DoubleSeriesStats startZStats = new DoubleSeriesStats();
        private final DoubleSeriesStats endZStats = new DoubleSeriesStats();
        private final DoubleSeriesStats sampleIntervalStats = new DoubleSeriesStats();
        private final String horizontalUnit;
        private final int sampleFormatCode;
        private final String textualHeader;
        private final Set<Integer> coordinateUnitCodes = new HashSet<>();
        private final Set<Short> traceValueUnitCodes = new HashSet<>();
        private long traceCount;
        private long invalidTraceCount;
        private boolean truncated;

        private StatsAccumulator(String horizontalUnit, int sampleFormatCode, String textualHeader) {
            this.horizontalUnit = horizontalUnit;
            this.sampleFormatCode = sampleFormatCode;
            this.textualHeader = textualHeader;
        }

        private void recordTrace(int inline, int crossline, int coordinateUnitsCode, short traceValueUnitCode,
                                 double x, double y, int delayMilliseconds, int sampleIntervalMicros, int sampleCount) {
            traceCount++;
            coordinateUnitCodes.add(coordinateUnitsCode);
            traceValueUnitCodes.add(traceValueUnitCode);

            inlineStats.add(inline);
            crosslineStats.add(crossline);
            if (Double.isFinite(x)) {
                xStats.add(x);
            }
            if (Double.isFinite(y)) {
                yStats.add(y);
            }

            if (sampleCount > 0 && sampleIntervalMicros > 0) {
                double startSeconds = delayMilliseconds / 1000.0d;
                double sampleIntervalSeconds = sampleIntervalMicros / 1_000_000.0d;
                double endSeconds = startSeconds + sampleIntervalSeconds * Math.max(0, sampleCount - 1);

                startZStats.add(startSeconds);
                endZStats.add(endSeconds);
                sampleIntervalStats.add(sampleIntervalSeconds);
            } else {
                invalidTraceCount++;
            }
        }

        private void markTruncated() {
            truncated = true;
        }

        private SegyStatistics build() {
            SegyStatistics.LongSeriesSummary inlineSummary = inlineStats.toSummary();
            SegyStatistics.LongSeriesSummary crosslineSummary = crosslineStats.toSummary();
            SegyStatistics.DoubleSeriesSummary xSummary = xStats.toSummary();
            SegyStatistics.DoubleSeriesSummary ySummary = yStats.toSummary();

            OptionalDouble minStart = startZStats.min();
            OptionalDouble maxEnd = endZStats.max();
            OptionalDouble minSampleInterval = sampleIntervalStats.min();
            OptionalDouble maxSampleInterval = sampleIntervalStats.max();

            SegyStatistics.VerticalRange verticalRange = new SegyStatistics.VerticalRange(
                    minStart,
                    maxEnd,
                    minSampleInterval,
                    maxSampleInterval);

            String coordinateUnits = describeCoordinateUnits(horizontalUnit, coordinateUnitCodes);
            String traceValueUnits = describeTraceValueUnits(traceValueUnitCodes);
            String sampleFormatDescription = describeSampleFormat(sampleFormatCode);
            Optional<String> crsHint = findCrsHint(textualHeader);

            return new SegyStatistics(
                    traceCount,
                    invalidTraceCount,
                    truncated,
                    inlineSummary,
                    crosslineSummary,
                    xSummary,
                    ySummary,
                    verticalRange,
                    horizontalUnit,
                    "seconds",
                    coordinateUnits,
                    traceValueUnits,
                    sampleFormatCode,
                    sampleFormatDescription,
                    crsHint);
        }
    }

    private static final class LongSeriesStats {
        private boolean hasValue;
        private boolean hasNonZero;
        private long min = Long.MAX_VALUE;
        private long max = Long.MIN_VALUE;
        private long minPositiveStep = Long.MAX_VALUE;
        private Long previous;
        private Long firstValue;
        private boolean sawVariation;

        private void add(long value) {
            if (!hasValue) {
                hasValue = true;
                firstValue = value;
            } else if (!sawVariation && firstValue != null && firstValue != value) {
                sawVariation = true;
            }
            if (value != 0) {
                hasNonZero = true;
            }
            if (value < min) {
                min = value;
            }
            if (value > max) {
                max = value;
            }
            if (previous != null) {
                long diff = Math.abs(value - previous);
                if (diff > 0 && diff < minPositiveStep) {
                    minPositiveStep = diff;
                }
            }
            previous = value;
        }

        private SegyStatistics.LongSeriesSummary toSummary() {
            if (!hasValue) {
                return new SegyStatistics.LongSeriesSummary(OptionalLong.empty(), OptionalLong.empty(), OptionalLong.empty());
            }
            if (!hasNonZero && !sawVariation) {
                return new SegyStatistics.LongSeriesSummary(OptionalLong.empty(), OptionalLong.empty(), OptionalLong.empty());
            }
            OptionalLong minOpt = OptionalLong.of(min);
            OptionalLong maxOpt = OptionalLong.of(max);
            OptionalLong increment = minPositiveStep == Long.MAX_VALUE ? OptionalLong.empty() : OptionalLong.of(minPositiveStep);
            return new SegyStatistics.LongSeriesSummary(minOpt, maxOpt, increment);
        }
    }

    private static final class DoubleSeriesStats {
        private boolean hasValue;
        private double min = Double.POSITIVE_INFINITY;
        private double max = Double.NEGATIVE_INFINITY;
        private double minPositiveStep = Double.POSITIVE_INFINITY;
        private Double previous;

        private void add(double value) {
            if (!hasValue) {
                hasValue = true;
                min = value;
                max = value;
            } else {
                if (value < min) {
                    min = value;
                }
                if (value > max) {
                    max = value;
                }
            }
            if (previous != null) {
                double diff = Math.abs(value - previous);
                if (diff > 1e-12 && diff < minPositiveStep) {
                    minPositiveStep = diff;
                }
            }
            previous = value;
        }

        private OptionalDouble min() {
            return hasValue ? OptionalDouble.of(min) : OptionalDouble.empty();
        }

        private OptionalDouble max() {
            return hasValue ? OptionalDouble.of(max) : OptionalDouble.empty();
        }

        private OptionalDouble increment() {
            return minPositiveStep == Double.POSITIVE_INFINITY ? OptionalDouble.empty() : OptionalDouble.of(minPositiveStep);
        }

        private SegyStatistics.DoubleSeriesSummary toSummary() {
            return new SegyStatistics.DoubleSeriesSummary(min(), max(), increment());
        }
    }
}
