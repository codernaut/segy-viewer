package com.example.segyreader;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.nio.file.Path;
import java.util.concurrent.ExecutionException;

import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTabbedPane;
import javax.swing.JProgressBar;
import javax.swing.SwingWorker;
import javax.swing.UIManager;
import javax.swing.UnsupportedLookAndFeelException;

import javafx.application.Platform;
import javafx.embed.swing.JFXPanel;
import javafx.scene.Scene;

public final class SegyReaderFrame extends JFrame {
    private final SegyFileReader reader;
    private final JButton openButton;
    private final JTextArea outputArea;
    private final JLabel statusLabel;
    private final JProgressBar progressBar;
    private final JFileChooser fileChooser;
    private final JTabbedPane tabbedPane;
    private final JFXPanel viewerPanel;
    private SegySliceViewer sliceViewer;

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
        viewerPanel = new JFXPanel();
        initializeViewer();
        tabbedPane = new JTabbedPane();
        tabbedPane.addTab("Report", new JScrollPane(outputArea));
        tabbedPane.addTab("Viewer", viewerPanel);

        openButton.addActionListener(event -> onOpenFile());

        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT));
        controls.add(openButton);

        add(controls, BorderLayout.NORTH);
        add(tabbedPane, BorderLayout.CENTER);
        add(buildStatusPanel(), BorderLayout.SOUTH);

        pack();
    }

    private void initializeViewer() {
        Platform.runLater(() -> {
            sliceViewer = new SegySliceViewer();
            viewerPanel.setScene(new Scene(sliceViewer));
        });
    }

    @Override
    public void dispose() {
        Platform.runLater(() -> {
            if (sliceViewer != null) {
                sliceViewer.dispose();
            }
        });
        super.dispose();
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
        Platform.runLater(() -> {
            if (sliceViewer != null) {
                sliceViewer.setVolume(null);
                sliceViewer.resetView();
            }
        });

        new AnalysisWorker(path).execute();
    }

    private final class AnalysisWorker extends SwingWorker<SegyAnalysis, Void> {
        private final Path path;
        private Path absolutePath;
        private AnalysisWorker(Path path) {
            this.path = path;
        }

        @Override
        protected SegyAnalysis doInBackground() throws Exception {
            absolutePath = path.toAbsolutePath();
            return reader.analyze(absolutePath, true);
        }

        @Override
        protected void done() {
            try {
                SegyAnalysis analysis = get();
                SegyStatistics statistics = analysis.statistics();
                Path reportPath = absolutePath != null ? absolutePath : path.toAbsolutePath();
                outputArea.setText(SegyStatisticsFormatter.format(reportPath, statistics));
                SegyVolume volume = analysis.volume();
                Platform.runLater(() -> {
                    if (sliceViewer != null) {
                        sliceViewer.setVolume(volume);
                    }
                });
                statusLabel.setText("Loaded " + path + ".");
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                statusLabel.setText("Analysis interrupted.");
            } catch (ExecutionException ex) {
                Throwable cause = ex.getCause();
                outputArea.setText("Failed to analyze: " + (cause != null ? cause.getMessage() : ex.getMessage()));
                statusLabel.setText("Could not read file.");
                Platform.runLater(() -> {
                    if (sliceViewer != null) {
                        sliceViewer.setVolume(null);
                    }
                });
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
