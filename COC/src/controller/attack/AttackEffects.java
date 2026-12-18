package controller.attack;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import javafx.animation.AnimationTimer;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.ParallelTransition;
import javafx.animation.ScaleTransition;
import javafx.animation.Timeline;
import javafx.animation.TranslateTransition;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.effect.BlendMode;
import javafx.scene.effect.ColorAdjust;
import javafx.scene.effect.DropShadow;
import javafx.scene.effect.Glow;
import javafx.scene.image.ImageView;
import javafx.scene.layout.AnchorPane;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.RadialGradient;
import javafx.scene.paint.Stop;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Shape;
import javafx.scene.shape.StrokeLineCap;
import javafx.util.Duration;

/**
 * Visual effects for combat. Every method must be called on the FX thread.
 * Effect nodes are mouse-transparent so they never swallow deploy clicks,
 * and they remove themselves when their animation ends.
 */
public class AttackEffects {
    private static final Interpolator EASE_OUT = Interpolator.SPLINE(0.2, 0.8, 0.3, 1.0);
    /** Ease-out that overshoots the end value a little before settling. */
    private static final Interpolator BACK_OUT = new Interpolator() {
        @Override
        protected double curve(double t) {
            double s = 1.70158;
            double u = t - 1;
            return u * u * ((s + 1) * u + s) + 1;
        }
    };
    private static final Object PULSE_KEY = new Object();
    private static final Object DESTROYED_KEY = new Object();

    private AttackEffects() {
    }

    /** A hit: bright core, expanding shockwave ring and a spray of sparks. */
    public static void flashImpact(AnchorPane root, double x, double y, Color color) {
        Circle core = new Circle(x, y, 10, glowFill(color));
        core.setBlendMode(BlendMode.ADD);
        Circle ring = new Circle(x, y, 6, Color.TRANSPARENT);
        ring.setStroke(color.brighter());
        ring.setStrokeWidth(3);
        addEffectNodes(root, ring, core);

        ScaleTransition coreGrow = new ScaleTransition(Duration.millis(220), core);
        coreGrow.setFromX(0.4);
        coreGrow.setFromY(0.4);
        coreGrow.setToX(1.6);
        coreGrow.setToY(1.6);
        coreGrow.setInterpolator(EASE_OUT);
        FadeTransition coreFade = fade(core, 220);

        Timeline ringWave = new Timeline(
                new KeyFrame(Duration.ZERO,
                        new KeyValue(ring.radiusProperty(), 6),
                        new KeyValue(ring.strokeWidthProperty(), 4),
                        new KeyValue(ring.opacityProperty(), 0.9)),
                new KeyFrame(Duration.millis(380),
                        new KeyValue(ring.radiusProperty(), 30, EASE_OUT),
                        new KeyValue(ring.strokeWidthProperty(), 0.5, EASE_OUT),
                        new KeyValue(ring.opacityProperty(), 0, Interpolator.EASE_IN)));

        ParallelTransition all = new ParallelTransition(coreGrow, coreFade, ringWave);
        all.setOnFinished(e -> root.getChildren().removeAll(core, ring));
        all.play();

        sparks(root, x, y, color, 7, 26, 360);
    }

    /** A struck building: quick squash and a white flash. Safe to call repeatedly. */
    public static void pulse(ImageView view) {
        Object running = view.getProperties().get(PULSE_KEY);
        if (running instanceof ParallelTransition previous) {
            previous.stop();
        }
        view.setScaleX(1);
        view.setScaleY(1);

        ScaleTransition squash = new ScaleTransition(Duration.millis(70), view);
        squash.setToX(1.1);
        squash.setToY(0.92);
        squash.setAutoReverse(true);
        squash.setCycleCount(2);

        ColorAdjust tint = new ColorAdjust();
        view.setEffect(tint);
        Timeline flash = new Timeline(
                new KeyFrame(Duration.ZERO, new KeyValue(tint.brightnessProperty(), 0.55)),
                new KeyFrame(Duration.millis(200), new KeyValue(tint.brightnessProperty(), 0, Interpolator.EASE_OUT)));

        ParallelTransition hit = new ParallelTransition(squash, flash);
        hit.setOnFinished(e -> {
            view.setEffect(null);
            view.getProperties().remove(PULSE_KEY);
        });
        view.getProperties().put(PULSE_KEY, hit);
        hit.play();
    }

    /**
     * A glowing shot with a fading trail that homes in on {@code target}
     * (re-read every frame, so it follows a moving unit). {@code onHit} runs on arrival.
     */
    public static void projectile(AnchorPane root, double fromX, double fromY,
            Supplier<Point2D> target, Color color, double millis, Runnable onHit) {
        Circle orb = new Circle(fromX, fromY, 4.5, glowFill(color));
        orb.setEffect(new Glow(0.8));
        addEffectNodes(root, orb);

        new AnimationTimer() {
            private long start = -1;
            private long lastTrail;
            private Point2D last = new Point2D(fromX, fromY);

            @Override
            public void handle(long now) {
                if (start < 0) {
                    start = now;
                }
                double t = Math.min(1.0, (now - start) / 1_000_000.0 / millis);
                Point2D aim = target.get();
                if (aim != null) {
                    last = aim;
                }
                double x = fromX + (last.getX() - fromX) * t;
                // slight arc so shots read as lobbed rather than sliding
                double arc = Math.sin(Math.PI * t) * Math.min(24, last.distance(fromX, fromY) * 0.15);
                double y = fromY + (last.getY() - fromY) * t - arc;
                orb.setCenterX(x);
                orb.setCenterY(y);
                if (now - lastTrail > 25_000_000L) {
                    lastTrail = now;
                    trailDot(root, x, y, color);
                }
                if (t >= 1.0) {
                    stop();
                    root.getChildren().remove(orb);
                    if (onHit != null) {
                        onHit.run();
                    }
                }
            }
        }.start();
    }

    /** Makes a beam glow and flicker until it is taken off the scene. */
    public static void energize(Shape beam, Color color) {
        beam.setStrokeLineCap(StrokeLineCap.ROUND);
        beam.setMouseTransparent(true);
        DropShadow glow = new DropShadow(14, color);
        glow.setSpread(0.35);
        beam.setEffect(glow);
        Timeline flicker = new Timeline(
                new KeyFrame(Duration.ZERO,
                        new KeyValue(beam.strokeWidthProperty(), 2),
                        new KeyValue(glow.radiusProperty(), 10)),
                new KeyFrame(Duration.millis(90),
                        new KeyValue(beam.strokeWidthProperty(), 5),
                        new KeyValue(glow.radiusProperty(), 20)));
        flicker.setAutoReverse(true);
        flicker.setCycleCount(Timeline.INDEFINITE);
        beam.parentProperty().addListener((obs, was, now) -> {
            if (now == null) {
                // the beam is re-added within the same pulse when it is refreshed
                javafx.application.Platform.runLater(() -> {
                    if (beam.getParent() == null) {
                        flicker.stop();
                    }
                });
            }
        });
        flicker.play();
    }

    /** A unit appearing: pops in with a little overshoot and a dust ring. */
    public static void spawn(AnchorPane root, ImageView view) {
        Point2D c = center(view);
        double footY = c.getY() + view.getBoundsInLocal().getHeight() / 3;
        view.setScaleX(0.2);
        view.setScaleY(0.2);
        view.setOpacity(0);
        ScaleTransition pop = new ScaleTransition(Duration.millis(280), view);
        pop.setToX(1);
        pop.setToY(1);
        pop.setInterpolator(BACK_OUT);
        FadeTransition in = new FadeTransition(Duration.millis(180), view);
        in.setToValue(1);
        new ParallelTransition(pop, in).play();

        Circle dust = new Circle(c.getX(), footY, 4,
                Color.TRANSPARENT);
        dust.setStroke(Color.rgb(230, 220, 190, 0.8));
        dust.setStrokeWidth(3);
        dust.setScaleY(0.45);
        addEffectNodes(root, dust);
        Timeline ring = new Timeline(new KeyFrame(Duration.millis(400),
                new KeyValue(dust.radiusProperty(), 32, EASE_OUT),
                new KeyValue(dust.opacityProperty(), 0, Interpolator.EASE_IN)));
        ring.setOnFinished(e -> root.getChildren().remove(dust));
        ring.play();
    }

    /**
     * Takes a dead unit off the board at once (so towers stop targeting it)
     * and leaves a ghost that fades, rises and shrinks in its place.
     */
    public static void unitDeath(AnchorPane root, ImageView view) {
        if (!root.getChildren().contains(view)) {
            return;
        }
        Point2D c = center(view);
        ImageView ghost = replaceWithGhost(root, view);
        if (ghost == null) {
            return;
        }
        ghost.setEffect(new ColorAdjust(0, -0.8, -0.2, 0));
        TranslateTransition rise = new TranslateTransition(Duration.millis(600), ghost);
        rise.setByY(-18);
        ScaleTransition shrink = new ScaleTransition(Duration.millis(600), ghost);
        shrink.setToX(0.6);
        shrink.setToY(0.6);
        FadeTransition out = fade(ghost, 600);
        ParallelTransition all = new ParallelTransition(rise, shrink, out);
        all.setInterpolator(Interpolator.EASE_IN);
        all.setOnFinished(e -> root.getChildren().remove(ghost));
        all.play();
        smoke(root, c.getX(), c.getY(), 4, 14);
    }

    /**
     * Takes a destroyed building off the board at once and plays an explosion:
     * a fireball, a shockwave, debris and smoke, while the building collapses.
     */
    public static void destroyBuilding(AnchorPane root, ImageView view) {
        if (view.getProperties().putIfAbsent(DESTROYED_KEY, Boolean.TRUE) != null) {
            return;
        }
        if (!root.getChildren().contains(view)) {
            return;
        }
        Point2D c = center(view);
        Bounds b = view.getBoundsInParent();
        double size = Math.max(b.getWidth(), b.getHeight());
        ImageView ghost = replaceWithGhost(root, view);
        if (ghost != null) {
            ghost.setEffect(new ColorAdjust(0, -0.4, -0.35, 0));
            ScaleTransition collapse = new ScaleTransition(Duration.millis(450), ghost);
            collapse.setToX(1.08);
            collapse.setToY(0.15);
            collapse.setInterpolator(Interpolator.EASE_IN);
            TranslateTransition sink = new TranslateTransition(Duration.millis(450), ghost);
            sink.setByY(b.getHeight() * 0.4);
            sink.setInterpolator(Interpolator.EASE_IN);
            FadeTransition out = fade(ghost, 450);
            ParallelTransition fall = new ParallelTransition(collapse, sink, out);
            fall.setOnFinished(e -> root.getChildren().remove(ghost));
            fall.play();
        }

        Color fire = Color.web("#FF8C1A");
        Circle fireball = new Circle(c.getX(), c.getY(), size * 0.25, glowFill(fire));
        fireball.setBlendMode(BlendMode.ADD);
        Circle shock = new Circle(c.getX(), c.getY(), size * 0.2, Color.TRANSPARENT);
        shock.setStroke(Color.web("#FFE7A3"));
        shock.setStrokeWidth(5);
        addEffectNodes(root, shock, fireball);

        Timeline blast = new Timeline(
                new KeyFrame(Duration.ZERO,
                        new KeyValue(fireball.scaleXProperty(), 0.3),
                        new KeyValue(fireball.scaleYProperty(), 0.3),
                        new KeyValue(fireball.opacityProperty(), 1)),
                new KeyFrame(Duration.millis(450),
                        new KeyValue(fireball.scaleXProperty(), 2.2, EASE_OUT),
                        new KeyValue(fireball.scaleYProperty(), 2.2, EASE_OUT),
                        new KeyValue(fireball.opacityProperty(), 0, Interpolator.EASE_IN)),
                new KeyFrame(Duration.ZERO,
                        new KeyValue(shock.radiusProperty(), size * 0.2),
                        new KeyValue(shock.opacityProperty(), 1)),
                new KeyFrame(Duration.millis(550),
                        new KeyValue(shock.radiusProperty(), size * 1.3, EASE_OUT),
                        new KeyValue(shock.strokeWidthProperty(), 0.5, EASE_OUT),
                        new KeyValue(shock.opacityProperty(), 0, Interpolator.EASE_IN)));
        blast.setOnFinished(e -> root.getChildren().removeAll(fireball, shock));
        blast.play();

        sparks(root, c.getX(), c.getY(), fire, 14, size * 0.9, 650);
        sparks(root, c.getX(), c.getY(), Color.web("#5A4632"), 8, size * 0.6, 700);
        smoke(root, c.getX(), c.getY(), 7, size * 0.5);
        shake(root);
    }

    // ---------------------------------------------------------------- helpers

    private static void sparks(AnchorPane root, double x, double y, Color color,
            int count, double reach, double millis) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        for (int i = 0; i < count; i++) {
            double angle = rnd.nextDouble(Math.PI * 2);
            double dist = reach * rnd.nextDouble(0.5, 1.0);
            Circle spark = new Circle(x, y, rnd.nextDouble(1.2, 2.8), color.brighter());
            addEffectNodes(root, spark);
            Timeline fly = new Timeline(new KeyFrame(Duration.millis(millis * rnd.nextDouble(0.7, 1.0)),
                    new KeyValue(spark.translateXProperty(), Math.cos(angle) * dist, EASE_OUT),
                    // a touch of gravity: sparks fall a bit as they fly
                    new KeyValue(spark.translateYProperty(), Math.sin(angle) * dist + reach * 0.3, EASE_OUT),
                    new KeyValue(spark.opacityProperty(), 0, Interpolator.EASE_IN),
                    new KeyValue(spark.radiusProperty(), 0.4)));
            fly.setOnFinished(e -> root.getChildren().remove(spark));
            fly.play();
        }
    }

    private static void smoke(AnchorPane root, double x, double y, int count, double spread) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        for (int i = 0; i < count; i++) {
            Circle puff = new Circle(x + rnd.nextDouble(-spread, spread) * 0.5,
                    y + rnd.nextDouble(-spread, spread) * 0.3, rnd.nextDouble(5, 9),
                    Color.rgb(70, 65, 60, 0.55));
            addEffectNodes(root, puff);
            Duration d = Duration.millis(rnd.nextDouble(700, 1100));
            Timeline drift = new Timeline(new KeyFrame(d,
                    new KeyValue(puff.translateYProperty(), -rnd.nextDouble(20, 45), EASE_OUT),
                    new KeyValue(puff.translateXProperty(), rnd.nextDouble(-12, 12), EASE_OUT),
                    new KeyValue(puff.scaleXProperty(), 2.4, EASE_OUT),
                    new KeyValue(puff.scaleYProperty(), 2.4, EASE_OUT),
                    new KeyValue(puff.opacityProperty(), 0, Interpolator.EASE_IN)));
            drift.setDelay(Duration.millis(rnd.nextDouble(0, 150)));
            drift.setOnFinished(e -> root.getChildren().remove(puff));
            drift.play();
        }
    }

    private static void trailDot(AnchorPane root, double x, double y, Color color) {
        Circle dot = new Circle(x, y, 3, color.deriveColor(0, 1, 1, 0.6));
        addEffectNodes(root, dot);
        Timeline fadeOut = new Timeline(new KeyFrame(Duration.millis(220),
                new KeyValue(dot.radiusProperty(), 0.5),
                new KeyValue(dot.opacityProperty(), 0)));
        fadeOut.setOnFinished(e -> root.getChildren().remove(dot));
        fadeOut.play();
    }

    private static void shake(AnchorPane root) {
        if (root.getTranslateX() != 0 || root.getTranslateY() != 0) {
            return; // already shaking
        }
        Timeline shake = new Timeline();
        double[] offsets = {5, -4, 3, -2, 1, 0};
        for (int i = 0; i < offsets.length; i++) {
            shake.getKeyFrames().add(new KeyFrame(Duration.millis(40 * (i + 1)),
                    new KeyValue(root.translateXProperty(), offsets[i]),
                    new KeyValue(root.translateYProperty(), -offsets[i] * 0.6)));
        }
        shake.setOnFinished(e -> {
            root.setTranslateX(0);
            root.setTranslateY(0);
        });
        shake.play();
    }

    /** Swaps {@code view} for a non-interactive copy at the same spot and depth. */
    private static ImageView replaceWithGhost(AnchorPane root, ImageView view) {
        int index = root.getChildren().indexOf(view);
        if (index < 0) {
            return null;
        }
        ImageView ghost = new ImageView(view.getImage());
        ghost.setViewport(view.getViewport());
        ghost.setX(view.getX());
        ghost.setY(view.getY());
        ghost.setFitWidth(view.getFitWidth());
        ghost.setFitHeight(view.getFitHeight());
        ghost.setPreserveRatio(view.isPreserveRatio());
        ghost.setTranslateX(view.getTranslateX());
        ghost.setTranslateY(view.getTranslateY());
        ghost.setRotate(view.getRotate());
        ghost.setScaleX(view.getScaleX());
        ghost.setScaleY(view.getScaleY());
        ghost.setMouseTransparent(true);
        root.getChildren().set(index, ghost);
        return ghost;
    }

    private static void addEffectNodes(AnchorPane root, Node... nodes) {
        for (Node node : nodes) {
            node.setMouseTransparent(true);
        }
        root.getChildren().addAll(List.of(nodes));
    }

    private static FadeTransition fade(Node node, double millis) {
        FadeTransition fade = new FadeTransition(Duration.millis(millis), node);
        fade.setToValue(0);
        return fade;
    }

    private static RadialGradient glowFill(Color color) {
        return new RadialGradient(0, 0, 0.5, 0.5, 0.5, true, CycleMethod.NO_CYCLE,
                new Stop(0, Color.WHITE),
                new Stop(0.35, color.brighter()),
                new Stop(1, color.deriveColor(0, 1, 1, 0)));
    }

    /** Centre of a node in its parent's coordinates (includes PathTransition translation). */
    public static Point2D center(Node node) {
        Bounds b = node.getBoundsInParent();
        return new Point2D(b.getCenterX(), b.getCenterY());
    }
}
