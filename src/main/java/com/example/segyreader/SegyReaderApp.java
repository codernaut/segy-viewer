package com.example.segyreader;

import java.awt.EventQueue;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

public final class SegyReaderApp {
    private SegyReaderApp() {
    }

    public static void main(String[] args) {
        if (args.length == 0) {
            launchUi();
            return;
        }

        if (isHelpFlag(args[0])) {
            printUsage();
            return;
        }

        Path segyPath = Paths.get(args[0]).toAbsolutePath();
        if (!Files.isRegularFile(segyPath)) {
            System.err.printf("Path '%s' is not a readable SEG-Y file.%n", segyPath);
            System.exit(1);
            return;
        }

        SegyFileReader reader = new SegyFileReader();
        try {
            SegyStatistics statistics = reader.analyze(segyPath);
            System.out.println(SegyStatisticsFormatter.format(segyPath, statistics));
        } catch (IOException ex) {
            System.err.printf("Failed to analyze '%s': %s%n", segyPath, ex.getMessage());
            System.exit(2);
        }
    }

    private static boolean isHelpFlag(String flag) {
        return "-h".equalsIgnoreCase(flag) || "--help".equalsIgnoreCase(flag);
    }

    private static void printUsage() {
        System.out.println("Usage: segyreader <path-to-segy-file>");
        System.out.println("Run without arguments to launch the desktop UI.");
        System.out.println("Prints inline, crossline, XY, and Z statistics for SEG-Y volumes.");
    }

    private static void launchUi() {
        if (GraphicsEnvironment.isHeadless()) {
            System.err.println("GUI mode is unavailable in a headless environment.");
            System.exit(3);
            return;
        }
        EventQueue.invokeLater(() -> {
            SegyReaderFrame frame = new SegyReaderFrame(new SegyFileReader());
            frame.setVisible(true);
        });
    }
}
