package com.example.segyreader;

import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;

public record SegyStatistics(
        long traceCount,
        long invalidTraceCount,
        boolean truncated,
        LongSeriesSummary inline,
        LongSeriesSummary crossline,
        DoubleSeriesSummary x,
        DoubleSeriesSummary y,
        VerticalRange verticalRange,
        String horizontalUnit,
        String verticalUnit,
        String coordinateUnits,
        String traceValueUnits,
        int sampleFormatCode,
        String sampleFormatDescription,
        Optional<String> coordinateReferenceHint) {

    public record LongSeriesSummary(OptionalLong min, OptionalLong max, OptionalLong increment) {
        public boolean present() {
            return min.isPresent();
        }
    }

    public record DoubleSeriesSummary(OptionalDouble min, OptionalDouble max, OptionalDouble increment) {
        public boolean present() {
            return min.isPresent();
        }
    }

    public record VerticalRange(OptionalDouble minStartSeconds,
                                 OptionalDouble maxEndSeconds,
                                 OptionalDouble minSampleIntervalSeconds,
                                 OptionalDouble maxSampleIntervalSeconds) {
        public boolean present() {
            return minStartSeconds.isPresent() && maxEndSeconds.isPresent();
        }
    }
}
