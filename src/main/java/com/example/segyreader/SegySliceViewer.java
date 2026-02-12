package com.example.segyreader;

import com.example.segyreader.SegyVolume.SliceData;
import com.example.segyreader.SegyVolume.SliceType;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Group;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.Slider;
import javafx.scene.control.ToolBar;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelWriter;
import javafx.scene.image.WritableImage;
import javafx.scene.input.MouseButton;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;

public final class SegySliceViewer extends BorderPane {
    private static final int CACHE_SIZE = 6;

    private final ComboBox<SliceType> sliceSelector;
    private final Slider inlineSlider;
    private final Slider crosslineSlider;
    private final Slider timeSlider;
    private final Label inlineLabel;
    private final Label crosslineLabel;
    private final Label timeLabel;
    private final ImageView imageView;
    private final Group imageGroup;
    private final StackPane displayPane;
    private final ProgressIndicator progressIndicator;
    private final ExecutorService executor;
    private final Map<SliceRequest, WritableImage> imageCache = new LinkedHashMap<>(CACHE_SIZE, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<SliceRequest, WritableImage> eldest) {
            return size() > CACHE_SIZE;
        }
    };

    private SegyVolume volume;
    private Future<?> currentTask;
    private double scale = 1.0;
    private double panAnchorX;
    private double panAnchorY;
    private double translateAnchorX;
    private double translateAnchorY;

    public SegySliceViewer() {
        sliceSelector = new ComboBox<>(FXCollections.observableArrayList(SliceType.values()));
        sliceSelector.getSelectionModel().select(SliceType.INLINE);
        sliceSelector.valueProperty().addListener((obs, oldVal, newVal) -> renderCurrentSlice());

        inlineSlider = createSlider();
        crosslineSlider = createSlider();
        timeSlider = createSlider();
        inlineLabel = new Label("Inline: n/a");
        crosslineLabel = new Label("Crossline: n/a");
        timeLabel = new Label("Time: n/a");

        ChangeListener<Number> sliderListener = (obs, oldVal, newVal) -> {
            if (!Objects.equals(oldVal, newVal)) {
                renderCurrentSlice();
            }
        };
        inlineSlider.valueProperty().addListener(sliderListener);
        crosslineSlider.valueProperty().addListener(sliderListener);
        timeSlider.valueProperty().addListener(sliderListener);

        ToolBar toolBar = buildToolbar();
        setTop(toolBar);

        imageView = new ImageView();
        imageView.setPreserveRatio(false);
        imageGroup = new Group(imageView);
        StackPane imageContainer = new StackPane(imageGroup);
        imageContainer.setStyle("-fx-background-color: #1e1e1e;");
        enablePanning(imageContainer);
        enableZooming(imageContainer);

        progressIndicator = new ProgressIndicator();
        progressIndicator.setVisible(false);

        displayPane = new StackPane(imageContainer, progressIndicator);
        StackPane.setAlignment(progressIndicator, Pos.CENTER);
        setCenter(displayPane);

        setPadding(new Insets(4));

        executor = Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "segy-slice-loader");
            thread.setDaemon(true);
            return thread;
        });
    }

    private ToolBar buildToolbar() {
        ToolBar toolBar = new ToolBar();
        toolBar.getItems().addAll(new Label("Slice:"), sliceSelector);

        HBox inlineBox = buildSliderBox("Inline", inlineSlider, inlineLabel);
        HBox crosslineBox = buildSliderBox("Crossline", crosslineSlider, crosslineLabel);
        HBox timeBox = buildSliderBox("Time", timeSlider, timeLabel);

        toolBar.getItems().addAll(inlineBox, crosslineBox, timeBox);
        return toolBar;
    }

    private Slider createSlider() {
        Slider slider = new Slider();
        slider.setMin(0);
        slider.setMax(0);
        slider.setValue(0);
        slider.setBlockIncrement(1);
        slider.setMajorTickUnit(1);
        slider.setMinorTickCount(0);
        slider.setSnapToTicks(true);
        slider.setDisable(true);
        return slider;
    }

    private HBox buildSliderBox(String labelText, Slider slider, Label valueLabel) {
        Label label = new Label(labelText + ":");
        label.setPadding(new Insets(0, 4, 0, 12));
        valueLabel.setMinWidth(120);
        slider.setPrefWidth(160);
        HBox box = new HBox(label, slider, valueLabel);
        box.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(slider, Priority.ALWAYS);
        return box;
    }

    public void setVolume(SegyVolume volume) {
        this.volume = volume;
        imageCache.clear();
        if (volume == null) {
            inlineSlider.setDisable(true);
            crosslineSlider.setDisable(true);
            timeSlider.setDisable(true);
            inlineLabel.setText("Inline: n/a");
            crosslineLabel.setText("Crossline: n/a");
            timeLabel.setText("Time: n/a");
            imageView.setImage(null);
            return;
        }
        try {
            volume.validateFormat();
        } catch (IOException ex) {
            inlineLabel.setText("Unsupported sample format");
            crosslineLabel.setText(ex.getMessage());
            imageView.setImage(null);
            return;
        }
        configureSliders();
        resetView();
        renderCurrentSlice();
    }

    private void configureSliders() {
        configureSlider(inlineSlider, volume.inlineValues().size());
        configureSlider(crosslineSlider, volume.crosslineValues().size());
        configureSlider(timeSlider, volume.maxSampleCount());

        inlineLabel.setText("Inline: " + currentInlineValue());
        crosslineLabel.setText("Crossline: " + currentCrosslineValue());
        timeLabel.setText(formatTimeLabel(currentSampleIndex()));
    }

    private void configureSlider(Slider slider, int size) {
        if (size <= 1) {
            slider.setDisable(true);
            slider.setMin(0);
            slider.setMax(0);
            slider.setValue(0);
        } else {
            slider.setDisable(false);
            slider.setMin(0);
            slider.setMax(size - 1);
            slider.setValue(Math.max(0, size / 2));
        }
    }

    private void renderCurrentSlice() {
        if (volume == null) {
            return;
        }
        SliceType type = sliceSelector.getValue();
        SliceRequest request = switch (type) {
            case INLINE -> new SliceRequest(type, currentInlineValue());
            case CROSSLINE -> new SliceRequest(type, currentCrosslineValue());
            case TIME -> new SliceRequest(type, currentSampleIndex());
        };
        updateLabels();
        WritableImage cached = imageCache.get(request);
        if (cached != null) {
            imageView.setImage(cached);
            return;
        }
        if (currentTask != null) {
            currentTask.cancel(true);
        }
        progressIndicator.setVisible(true);
        currentTask = executor.submit(() -> loadSlice(request));
    }

    private void loadSlice(SliceRequest request) {
        try {
            SliceData sliceData = switch (request.type()) {
                case INLINE -> volume.loadInlineSlice(request.index());
                case CROSSLINE -> volume.loadCrosslineSlice(request.index());
                case TIME -> volume.loadTimeSlice(request.index());
            };
            WritableImage image = convertToImage(sliceData);
            Platform.runLater(() -> {
                progressIndicator.setVisible(false);
                 imageCache.put(request, image);
                imageView.setImage(image);
                currentTask = null;
            });
        } catch (IOException ex) {
            Platform.runLater(() -> {
                progressIndicator.setVisible(false);
                inlineLabel.setText("Read error: " + ex.getMessage());
                currentTask = null;
            });
        }
    }

    private WritableImage convertToImage(SliceData sliceData) {
        float[][] data = sliceData.amplitudes();
        int height = data.length;
        if (height == 0) {
            return blankImage(1, 1);
        }
        int width = data[0].length;
        if (width == 0) {
            return blankImage(1, height);
        }
        WritableImage image = new WritableImage(width, height);
        PixelWriter writer = image.getPixelWriter();
        float maxAbs = 0f;
        for (float[] row : data) {
            for (float value : row) {
                if (!Float.isNaN(value)) {
                    float abs = Math.abs(value);
                    if (abs > maxAbs) {
                        maxAbs = abs;
                    }
                }
            }
        }
        if (maxAbs == 0f) {
            maxAbs = 1f;
        }
        for (int y = 0; y < height; y++) {
            float[] row = data[y];
            for (int x = 0; x < width; x++) {
                float value = row[x];
                double gray;
                if (Float.isNaN(value)) {
                    gray = 0.5;
                } else {
                    double normalized = Math.max(-1.0, Math.min(1.0, value / maxAbs));
                    gray = 0.5 + 0.5 * normalized;
                }
                int intensity = (int) Math.round(gray * 255.0);
                int argb = (0xFF << 24) | (intensity << 16) | (intensity << 8) | intensity;
                writer.setArgb(x, y, argb);
            }
        }
        return image;
    }

    private WritableImage blankImage(int width, int height) {
        int safeWidth = Math.max(1, width);
        int safeHeight = Math.max(1, height);
        WritableImage image = new WritableImage(safeWidth, safeHeight);
        PixelWriter writer = image.getPixelWriter();
        int argb = 0xFF808080;
        for (int y = 0; y < safeHeight; y++) {
            for (int x = 0; x < safeWidth; x++) {
                writer.setArgb(x, y, argb);
            }
        }
        return image;
    }

    private void updateLabels() {
        inlineLabel.setText("Inline: " + currentInlineValue());
        crosslineLabel.setText("Crossline: " + currentCrosslineValue());
        timeLabel.setText(formatTimeLabel(currentSampleIndex()));
    }

    private int currentInlineValue() {
        int index = (int) Math.round(inlineSlider.getValue());
        if (volume == null || volume.inlineValues().isEmpty()) {
            return index;
        }
        index = Math.max(0, Math.min(index, volume.inlineValues().size() - 1));
        return volume.inlineValues().get(index);
    }

    private int currentCrosslineValue() {
        int index = (int) Math.round(crosslineSlider.getValue());
        if (volume == null || volume.crosslineValues().isEmpty()) {
            return index;
        }
        index = Math.max(0, Math.min(index, volume.crosslineValues().size() - 1));
        return volume.crosslineValues().get(index);
    }

    private int currentSampleIndex() {
        return (int) Math.round(timeSlider.getValue());
    }

    private String formatTimeLabel(int sampleIndex) {
        if (volume == null || volume.sampleIntervalSeconds() <= 0) {
            return "Time: " + sampleIndex;
        }
        double seconds = volume.secondsFromSample(sampleIndex);
        double millis = seconds * 1000.0;
        return String.format("Time: %.2f ms", millis);
    }

    private void enableZooming(StackPane container) {
        container.addEventFilter(ScrollEvent.SCROLL, event -> {
            if (event.getDeltaY() == 0) {
                return;
            }
            double zoomFactor = event.getDeltaY() > 0 ? 1.1 : 0.9;
            scale = clamp(scale * zoomFactor, 0.2, 10.0);
            imageGroup.setScaleX(scale);
            imageGroup.setScaleY(scale);
            event.consume();
        });
    }

    private void enablePanning(StackPane container) {
        container.setOnMousePressed(event -> {
            if (event.getButton() == MouseButton.PRIMARY) {
                panAnchorX = event.getSceneX();
                panAnchorY = event.getSceneY();
                translateAnchorX = imageGroup.getTranslateX();
                translateAnchorY = imageGroup.getTranslateY();
            }
        });
        container.setOnMouseDragged(event -> {
            if (event.getButton() == MouseButton.PRIMARY) {
                imageGroup.setTranslateX(translateAnchorX + event.getSceneX() - panAnchorX);
                imageGroup.setTranslateY(translateAnchorY + event.getSceneY() - panAnchorY);
            }
        });
    }

    public void resetView() {
        scale = 1.0;
        imageGroup.setScaleX(scale);
        imageGroup.setScaleY(scale);
        imageGroup.setTranslateX(0);
        imageGroup.setTranslateY(0);
    }

    public void dispose() {
        if (currentTask != null) {
            currentTask.cancel(true);
        }
        executor.shutdownNow();
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private record SliceRequest(SliceType type, int index) {
    }
}
