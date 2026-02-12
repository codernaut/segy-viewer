package com.example.segyreader;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public final class SegyVolume {
    public enum SliceType {
        INLINE,
        CROSSLINE,
        TIME
    }

    public record TraceEntry(int inline,
                             int crossline,
                             long dataOffset,
                             int sampleCount,
                             double delaySeconds,
                             double sampleIntervalSeconds) {
    }

    public record SliceData(SliceType type, float[][] amplitudes) {
        public int width() {
            return amplitudes.length == 0 ? 0 : amplitudes[0].length;
        }

        public int height() {
            return amplitudes.length;
        }
    }

    private final Path path;
    private final int sampleFormatCode;
    private final int bytesPerSample;
    private final List<Integer> inlineValues;
    private final List<Integer> crosslineValues;
    private final Map<Integer, Map<Integer, TraceEntry>> tracesByInline;
    private final Map<Integer, Map<Integer, TraceEntry>> tracesByCrossline;
    private final int maxSampleCount;
    private final double sampleIntervalSeconds;
    private final double minDelaySeconds;

    SegyVolume(Path path,
               int sampleFormatCode,
               int bytesPerSample,
               List<Integer> inlineValues,
               List<Integer> crosslineValues,
               Map<Integer, Map<Integer, TraceEntry>> tracesByInline,
               Map<Integer, Map<Integer, TraceEntry>> tracesByCrossline,
               int maxSampleCount,
               double sampleIntervalSeconds,
               double minDelaySeconds) {
        this.path = path;
        this.sampleFormatCode = sampleFormatCode;
        this.bytesPerSample = bytesPerSample;
        this.inlineValues = List.copyOf(inlineValues);
        this.crosslineValues = List.copyOf(crosslineValues);
        this.tracesByInline = deepUnmodifiable(tracesByInline);
        this.tracesByCrossline = deepUnmodifiable(tracesByCrossline);
        this.maxSampleCount = maxSampleCount;
        this.sampleIntervalSeconds = sampleIntervalSeconds;
        this.minDelaySeconds = minDelaySeconds;
    }

    public Path path() {
        return path;
    }

    public List<Integer> inlineValues() {
        return inlineValues;
    }

    public List<Integer> crosslineValues() {
        return crosslineValues;
    }

    public int maxSampleCount() {
        return maxSampleCount;
    }

    public double sampleIntervalSeconds() {
        return sampleIntervalSeconds;
    }

    public double minDelaySeconds() {
        return minDelaySeconds;
    }

    public double maxTimeSeconds() {
        if (maxSampleCount <= 0 || sampleIntervalSeconds <= 0) {
            return minDelaySeconds;
        }
        return minDelaySeconds + (maxSampleCount - 1) * sampleIntervalSeconds;
    }

    public SliceData loadInlineSlice(int inline) throws IOException {
        Map<Integer, TraceEntry> traceMap = tracesByInline.get(inline);
        if (traceMap == null || traceMap.isEmpty()) {
            return emptySlice(SliceType.INLINE);
        }
        int width = crosslineValues.size();
        int height = maxSampleCount;
        float[][] grid = createNaNGrid(height, width);
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            for (int x = 0; x < width; x++) {
                int crossline = crosslineValues.get(x);
                TraceEntry entry = traceMap.get(crossline);
                if (entry == null) {
                    continue;
                }
                float[] samples = readTraceSamples(channel, entry);
                for (int y = 0; y < height; y++) {
                    if (y < samples.length) {
                        grid[y][x] = samples[y];
                    }
                }
            }
        }
        return new SliceData(SliceType.INLINE, grid);
    }

    public SliceData loadCrosslineSlice(int crossline) throws IOException {
        Map<Integer, TraceEntry> traceMap = tracesByCrossline.get(crossline);
        if (traceMap == null || traceMap.isEmpty()) {
            return emptySlice(SliceType.CROSSLINE);
        }
        int width = inlineValues.size();
        int height = maxSampleCount;
        float[][] grid = createNaNGrid(height, width);
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            for (int x = 0; x < width; x++) {
                int inline = inlineValues.get(x);
                TraceEntry entry = traceMap.get(inline);
                if (entry == null) {
                    continue;
                }
                float[] samples = readTraceSamples(channel, entry);
                for (int y = 0; y < height; y++) {
                    if (y < samples.length) {
                        grid[y][x] = samples[y];
                    }
                }
            }
        }
        return new SliceData(SliceType.CROSSLINE, grid);
    }

    public SliceData loadTimeSlice(int sampleIndex) throws IOException {
        int width = inlineValues.size();
        int height = crosslineValues.size();
        float[][] grid = createNaNGrid(height, width);
        if (sampleIndex < 0) {
            return new SliceData(SliceType.TIME, grid);
        }
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            ByteBuffer buffer = ByteBuffer.allocate(bytesPerSample).order(ByteOrder.BIG_ENDIAN);
            for (int y = 0; y < height; y++) {
                int crossline = crosslineValues.get(y);
                Map<Integer, TraceEntry> inlineMap = tracesByCrossline.get(crossline);
                if (inlineMap == null) {
                    continue;
                }
                for (int x = 0; x < width; x++) {
                    int inline = inlineValues.get(x);
                    TraceEntry entry = inlineMap.get(inline);
                    if (entry == null || sampleIndex >= entry.sampleCount()) {
                        continue;
                    }
                    buffer.clear();
                    long position = entry.dataOffset() + (long) sampleIndex * bytesPerSample;
                    int read = channel.read(buffer, position);
                    if (read < bytesPerSample) {
                        continue;
                    }
                    buffer.flip();
                    float value = decodeSample(buffer, sampleFormatCode);
                    grid[y][x] = value;
                }
            }
        }
        return new SliceData(SliceType.TIME, grid);
    }

    private float[] readTraceSamples(FileChannel channel, TraceEntry entry) throws IOException {
        int length = entry.sampleCount();
        ByteBuffer buffer = ByteBuffer.allocate(length * bytesPerSample).order(ByteOrder.BIG_ENDIAN);
        int read = channel.read(buffer, entry.dataOffset());
        if (read < length * bytesPerSample) {
            buffer.position(0);
            buffer.limit(Math.max(read, 0));
        }
        buffer.flip();
        float[] samples = new float[length];
        for (int i = 0; i < length && buffer.remaining() >= bytesPerSample; i++) {
            samples[i] = decodeSample(buffer, sampleFormatCode);
        }
        return samples;
    }

    private static float decodeSample(ByteBuffer buffer, int sampleFormatCode) throws IOException {
        return switch (sampleFormatCode) {
            case 1 -> ibmToFloat(buffer.getInt());
            case 2 -> buffer.getInt();
            case 3 -> buffer.getShort();
            case 4 -> buffer.getInt();
            case 5 -> buffer.getFloat();
            case 6 -> (float) buffer.getDouble();
            case 7 -> readThreeByteInteger(buffer);
            case 8 -> buffer.get();
            default -> throw new IOException("Unsupported data sample format code: " + sampleFormatCode);
        };
    }

    private static float ibmToFloat(int raw) {
        if (raw == 0) {
            return 0f;
        }
        int sign = raw >>> 31;
        int exponent = (raw >>> 24) & 0x7F;
        int mantissa = raw & 0x00FFFFFF;
        if (mantissa == 0) {
            return 0f;
        }
        double fraction = mantissa / (double) 0x0100_0000;
        double value = Math.pow(16.0, exponent - 64) * fraction;
        return sign == 0 ? (float) value : (float) -value;
    }

    private static float readThreeByteInteger(ByteBuffer buffer) {
        int b1 = Byte.toUnsignedInt(buffer.get());
        int b2 = Byte.toUnsignedInt(buffer.get());
        int b3 = Byte.toUnsignedInt(buffer.get());
        int value = (b1 << 16) | (b2 << 8) | b3;
        if ((value & 0x00800000) != 0) {
            value |= 0xFF000000;
        }
        return value;
    }

    private static float[][] createNaNGrid(int rows, int cols) {
        float[][] grid = new float[rows][cols];
        for (int y = 0; y < rows; y++) {
            for (int x = 0; x < cols; x++) {
                grid[y][x] = Float.NaN;
            }
        }
        return grid;
    }

    private static SliceData emptySlice(SliceType type) {
        return new SliceData(type, new float[0][0]);
    }

    private static Map<Integer, Map<Integer, TraceEntry>> deepUnmodifiable(Map<Integer, Map<Integer, TraceEntry>> source) {
        Map<Integer, Map<Integer, TraceEntry>> frozen = new LinkedHashMap<>(source.size());
        for (Map.Entry<Integer, Map<Integer, TraceEntry>> entry : source.entrySet()) {
            frozen.put(entry.getKey(), Collections.unmodifiableMap(new LinkedHashMap<>(entry.getValue())));
        }
        return Collections.unmodifiableMap(frozen);
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT,
                "SegyVolume[inlines=%d,crosslines=%d,samples=%d,format=%d]",
                inlineValues.size(), crosslineValues.size(), maxSampleCount, sampleFormatCode);
    }

    public Map<Integer, Map<Integer, TraceEntry>> tracesByInline() {
        return tracesByInline;
    }

    public Map<Integer, Map<Integer, TraceEntry>> tracesByCrossline() {
        return tracesByCrossline;
    }

    public int sampleFormatCode() {
        return sampleFormatCode;
    }

    public int bytesPerSample() {
        return bytesPerSample;
    }

    public boolean isSliceAvailable(SliceType type) {
        return switch (type) {
            case INLINE -> !inlineValues.isEmpty();
            case CROSSLINE -> !crosslineValues.isEmpty();
            case TIME -> maxSampleCount > 0;
        };
    }

    public int timeSampleFromSeconds(double seconds) {
        double relative = seconds - minDelaySeconds;
        if (sampleIntervalSeconds <= 0) {
            return (int) Math.round(relative);
        }
        return (int) Math.round(relative / sampleIntervalSeconds);
    }

    public double secondsFromSample(int sampleIndex) {
        return minDelaySeconds + sampleIndex * sampleIntervalSeconds;
    }

    public boolean supportsSampleFormat() {
        return switch (sampleFormatCode) {
            case 1, 2, 3, 4, 5, 6, 7, 8 -> true;
            default -> false;
        };
    }

    public void validateFormat() throws IOException {
        if (!supportsSampleFormat()) {
            throw new IOException("Sample format code " + sampleFormatCode + " is not supported for visualization.");
        }
    }

    static SegyVolume build(Path path,
                            int sampleFormatCode,
                            int bytesPerSample,
                            Map<Integer, Map<Integer, TraceEntry>> tracesByInline,
                            Map<Integer, Map<Integer, TraceEntry>> tracesByCrossline,
                            List<Integer> inlineValues,
                            List<Integer> crosslineValues,
                            int maxSampleCount,
                            double sampleIntervalSeconds,
                            double minDelaySeconds) {
        Objects.requireNonNull(path, "path");
        return new SegyVolume(path,
                sampleFormatCode,
                bytesPerSample,
                inlineValues,
                crosslineValues,
                tracesByInline,
                tracesByCrossline,
                maxSampleCount,
                sampleIntervalSeconds,
                minDelaySeconds);
    }
}
