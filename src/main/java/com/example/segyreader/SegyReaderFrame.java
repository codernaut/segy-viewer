package com.example.segyreader;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.ExecutionException;

import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JProgressBar;
import javax.swing.SwingWorker;
import javax.swing.UIManager;
import javax.swing.UnsupportedLookAndFeelException;

public final class SegyReaderFrame extends JFrame {
    private final SegyFileReader reader;
    private final JButton openButton;
    private final JTextArea outputArea;
    private final JLabel statusLabel;
    private final JProgressBar progressBar;
    private final JFileChooser fileChooser;

    public SegyReaderFrame(SegyFileReader reader) {
        super("SEG-Y Metadata Viewer");
        this.reader = reader;
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setMinimumSize(new Dimension(700, 500));
        setLocationByPlatform(true);

        openButton = new JButton("Open SEG-Y...");
        outputArea = buildOutputArea();
        statusLabel = new JLabel("Select a SEG-Y file to inspect.");
        progressBar = new JProgressBar();
        progressBar.setStringPainted(false);
        progressBar.setVisible(false);
        fileChooser = new JFileChooser();
        fileChooser.setFileFilter(new SegyFileFilter());

        openButton.addActionListener(event -> onOpenFile());

        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT));
        controls.add(openButton);

        add(controls, BorderLayout.NORTH);
        add(new JScrollPane(outputArea), BorderLayout.CENTER);
        add(buildStatusPanel(), BorderLayout.SOUTH);

        pack();
    }

    private JPanel buildStatusPanel() {
        JPanel panel = new JPanel(new BorderLayout(5, 0));
        panel.add(statusLabel, BorderLayout.CENTER);
        panel.add(progressBar, BorderLayout.EAST);
        return panel;
    }

    private JTextArea buildOutputArea() {
        JTextArea textArea = new JTextArea();
        textArea.setEditable(false);
        textArea.setLineWrap(false);
        textArea.setFont(UIManager.getFont("TextArea.font"));
        textArea.setText("Output will appear here once a file is analyzed.\n");
        return textArea;
    }

    private void onOpenFile() {
        int result = fileChooser.showOpenDialog(this);
        if (result != JFileChooser.APPROVE_OPTION || fileChooser.getSelectedFile() == null) {
            return;
        }
        Path path = fileChooser.getSelectedFile().toPath();
        analyzeAsync(path);
    }

    private void analyzeAsync(Path path) {
        outputArea.setText("");
        statusLabel.setText("Analyzing " + path + "...");
        openButton.setEnabled(false);
        progressBar.setIndeterminate(true);
        progressBar.setVisible(true);

        new AnalysisWorker(path).execute();
    }

    private final class AnalysisWorker extends SwingWorker<String, Void> {
        private final Path path;
        private AnalysisWorker(Path path) {
            this.path = path;
        }

        @Override
        protected String doInBackground() throws Exception {
            Path absolute = Paths.get(path.toString()).toAbsolutePath();
            SegyStatistics statistics = reader.analyze(absolute);
            return SegyStatisticsFormatter.format(absolute, statistics);
        }

        @Override
        protected void done() {
            try {
                outputArea.setText(get());
                statusLabel.setText("Loaded " + path + ".");
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                statusLabel.setText("Analysis interrupted.");
            } catch (ExecutionException ex) {
                Throwable cause = ex.getCause();
                outputArea.setText("Failed to analyze: " + (cause != null ? cause.getMessage() : ex.getMessage()));
                statusLabel.setText("Could not read file.");
            } finally {
                openButton.setEnabled(true);
                progressBar.setVisible(false);
                progressBar.setIndeterminate(false);
            }
        }
    }

    static {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (ClassNotFoundException | InstantiationException | IllegalAccessException |
                 UnsupportedLookAndFeelException ex) {
            // Fall back to default look and feel if system LAF cannot be applied.
        }
    }

    private static final class SegyFileFilter extends javax.swing.filechooser.FileFilter {
        @Override
        public boolean accept(java.io.File file) {
            if (file.isDirectory()) {
                return true;
            }
            String name = file.getName().toLowerCase();
            return name.endsWith(".sgy") || name.endsWith(".segy") || name.endsWith(".su");
        }

        @Override
        public String getDescription() {
            return "SEG-Y files (*.sgy, *.segy, *.su)";
        }
    }
}
