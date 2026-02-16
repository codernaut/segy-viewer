package com.example.segyreader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.OptionalDouble;

import org.junit.jupiter.api.Test;

class SegyFileReaderTest {
    private static final int TEXTUAL_HEADER_BYTES = 3200;
    private static final int BINARY_HEADER_BYTES = 400;
    private static final int TRACE_HEADER_BYTES = 240;
    private static final int TRACE_COORDINATE_SCALAR_OFFSET = 70;
    private static final int TRACE_COORDINATE_UNITS_OFFSET = 88;
    private static final int TRACE_GROUP_X_OFFSET = 80;
    private static final int TRACE_GROUP_Y_OFFSET = 84;
    private static final int TRACE_INLINE_OFFSET = 188;
    private static final int TRACE_CROSSLINE_OFFSET = 192;
    private static final int TRACE_SAMPLE_COUNT_OFFSET = 114;
    private static final int TRACE_SAMPLE_INTERVAL_OFFSET = 116;
    private static final int TRACE_VALUE_MEASUREMENT_UNIT_OFFSET = 202;

    @Test
    void analyzesSyntheticSegyFile() throws IOException {
        Path tempFile = Files.createTempFile("segy-reader-test", ".sgy");
        try {
            writeSyntheticSegy(tempFile);

            SegyFileReader reader = new SegyFileReader();
            SegyStatistics statistics = reader.analyze(tempFile);

            assertEquals(2L, statistics.traceCount());
            assertEquals(0L, statistics.invalidTraceCount());
            assertEquals("meters", statistics.horizontalUnit());
            assertEquals("seconds", statistics.verticalUnit());
            assertEquals("meters", statistics.coordinateUnits());
            assertEquals("pascals", statistics.traceValueUnits());
            assertEquals(5, statistics.sampleFormatCode());
            assertTrue(statistics.coordinateReferenceHint().orElse("").contains("EPSG:4326"));

            assertTrue(statistics.inline().present());
            assertEquals(1001L, statistics.inline().min().orElseThrow());
            assertEquals(1002L, statistics.inline().max().orElseThrow());
            assertEquals(1L, statistics.inline().increment().orElseThrow());

            assertTrue(statistics.crossline().present());
            assertEquals(5001L, statistics.crossline().min().orElseThrow());
            assertEquals(5002L, statistics.crossline().max().orElseThrow());
            assertEquals(1L, statistics.crossline().increment().orElseThrow());

            assertTrue(statistics.x().present());
            assertEquals(1000.0, statistics.x().min().orElseThrow(), 1e-6);
            assertEquals(1001.0, statistics.x().max().orElseThrow(), 1e-6);
            assertEquals(1.0, statistics.x().increment().orElseThrow(), 1e-6);

            assertTrue(statistics.y().present());
            assertEquals(2000.0, statistics.y().min().orElseThrow(), 1e-6);
            assertEquals(2001.5, statistics.y().max().orElseThrow(), 1e-6);

            SegyStatistics.VerticalRange verticalRange = statistics.verticalRange();
            assertTrue(verticalRange.present());
            assertEquals(0.0, verticalRange.minStartSeconds().orElseThrow(), 1e-9);
            assertEquals(0.008, verticalRange.maxEndSeconds().orElseThrow(), 1e-9);
            assertEquals(0.004, verticalRange.minSampleIntervalSeconds().orElseThrow(), 1e-9);
            assertEquals(0.004, verticalRange.maxSampleIntervalSeconds().orElseThrow(), 1e-9);
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }

    private void writeSyntheticSegy(Path file) throws IOException {
        try (SeekableByteChannel channel = Files.newByteChannel(file,
                StandardOpenOption.WRITE,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING)) {

            byte[] textual = buildTextualHeader();
            channel.write(ByteBuffer.wrap(textual));

            ByteBuffer binaryHeader = ByteBuffer.allocate(BINARY_HEADER_BYTES).order(ByteOrder.BIG_ENDIAN);
            binaryHeader.putShort(24, (short) 5); // sample format code
            binaryHeader.putShort(52, (short) 1); // measurement system meters
            binaryHeader.putShort(304, (short) 0); // no extended headers
            binaryHeader.position(0);
            channel.write(binaryHeader);

            writeTrace(channel, 1001, 5001, 100_000, 200_000, new double[]{1.0, 2.0, 3.0});
            writeTrace(channel, 1002, 5002, 100_100, 200_150, new double[]{1.5, 2.5, 3.5});
        }
    }

    private void writeTrace(SeekableByteChannel channel,
                            int inline,
                            int crossline,
                            int x,
                            int y,
                            double[] samples) throws IOException {
        ByteBuffer header = ByteBuffer.allocate(TRACE_HEADER_BYTES).order(ByteOrder.BIG_ENDIAN);
        header.putShort(TRACE_COORDINATE_SCALAR_OFFSET, (short) -100); // divide by 100
        header.putShort(TRACE_COORDINATE_UNITS_OFFSET, (short) 1); // length units
        header.putInt(TRACE_INLINE_OFFSET, inline);
        header.putInt(TRACE_CROSSLINE_OFFSET, crossline);
        header.putInt(TRACE_GROUP_X_OFFSET, x);
        header.putInt(TRACE_GROUP_Y_OFFSET, y);
        header.putShort(TRACE_SAMPLE_COUNT_OFFSET, (short) samples.length);
        header.putShort(TRACE_SAMPLE_INTERVAL_OFFSET, (short) 4000); // 4 ms
        header.putShort(TRACE_VALUE_MEASUREMENT_UNIT_OFFSET, (short) 3); // pascals
        header.position(0);
        channel.write(header);

        ByteBuffer sampleBuffer = ByteBuffer.allocate(samples.length * 4).order(ByteOrder.BIG_ENDIAN);
        for (double sample : samples) {
            sampleBuffer.putFloat((float) sample);
        }
        sampleBuffer.flip();
        channel.write(sampleBuffer);
    }

    private byte[] buildTextualHeader() {
        byte[] header = new byte[TEXTUAL_HEADER_BYTES];
        for (int i = 0; i < header.length; i++) {
            header[i] = 0x20; // space
        }
        byte[] crsLine = "C01 CRS: EPSG:4326".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(crsLine, 0, header, 0, crsLine.length);
        return header;
    }
}
