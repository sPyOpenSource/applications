package controller.attack;

import javafx.beans.InvalidationListener;
import javafx.beans.Observable;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;

/**
 * Draws images at their own proportions instead of stretched into the
 * entity's square box (JavaRA's Entity makes every box square), and keeps
 * one edge of the sprite still whenever its image changes. Call on the FX
 * thread.
 */
public final class Proportions {
    private static final Object INSTALLED = new Object();

    private Proportions() {
    }

    /**
     * Every image keeps the box's width and gets the height its shape asks for.
     * {@code anchorY} is the part of the sprite that stays put when the image
     * changes: 0 its top, 0.5 its middle, 1 its bottom.
     */
    public static void fitWidth(ImageView view, double anchorY) {
        install(view, false, anchorY);
    }

    /** Every image is made as large as fits inside the box, keeping its shape. */
    public static void contain(ImageView view, double anchorY) {
        install(view, true, anchorY);
    }

    private static void install(ImageView view, boolean contain, double anchorY) {
        if (view.getProperties().putIfAbsent(INSTALLED, Boolean.TRUE) != null) {
            return;
        }
        double boxW = view.getFitWidth();
        double boxH = view.getFitHeight();
        view.setPreserveRatio(false);
        apply(view, boxW, boxH, contain, anchorY);
        view.imageProperty().addListener((obs, was, now) -> apply(view, boxW, boxH, contain, anchorY));
    }

    private static void apply(ImageView view, double boxW, double boxH, boolean contain, double anchorY) {
        Image image = view.getImage();
        if (image == null) {
            return;
        }
        if (image.getWidth() <= 0 || image.getHeight() <= 0) {
            // still loading in the background: fit it once its size is known
            image.widthProperty().addListener(new InvalidationListener() {
                @Override
                public void invalidated(Observable o) {
                    image.widthProperty().removeListener(this);
                    if (view.getImage() == image) {
                        apply(view, boxW, boxH, contain, anchorY);
                    }
                }
            });
            return;
        }
        double scale = boxW / image.getWidth();
        if (contain) {
            scale = Math.min(scale, boxH / image.getHeight());
        }
        double w = image.getWidth() * scale;
        double h = image.getHeight() * scale;
        double centerX = view.getX() + view.getFitWidth() / 2;
        double keepY = view.getY() + view.getFitHeight() * anchorY;
        view.setFitWidth(w);
        view.setFitHeight(h);
        view.setX(centerX - w / 2);
        view.setY(keepY - h * anchorY);
    }
}
