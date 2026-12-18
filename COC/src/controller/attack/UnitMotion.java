package controller.attack;

import java.awt.image.BufferedImage;
import java.util.HashMap;

import javafx.animation.Interpolator;
import javafx.animation.Transition;
import javafx.embed.swing.SwingFXUtils;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.shape.LineTo;
import javafx.scene.shape.Path;
import javafx.util.Duration;

import cr0s.javara.entity.MobileEntity;
import cr0s.javara.entity.infantry.EntityGrenadeTrooper;
import cr0s.javara.entity.aircraft.DefBalloon;
import cr0s.javara.entity.aircraft.Dragon;
import cr0s.javara.entity.aircraft.EntityAircraft;
import cr0s.javara.entity.aircraft.GoblinBalloon;
import cr0s.javara.entity.infantry.china.Barbarian;
import cr0s.javara.entity.infantry.china.Wizard;
import cr0s.javara.resources.ResourceManager;
import cr0s.javara.resources.ShpTexture;

/**
 * Moves units by their real position (ImageView x/y) and animates them while
 * they go: infantry cycle the run frames of their sprite sheet in the
 * direction of travel, other ground units waddle, and fliers glide level with eased starts and stops. Also knows where an infantry
 * unit's hands are, so shots can leave from them.
 */
public final class UnitMotion {
    /** Milliseconds each run frame is shown. */
    private static final double RUN_FRAME_MS = 95;
    private static final Object FACING_KEY = new Object();

    private UnitMotion() {
    }

    /**
     * A move to the end point of {@code path}, the point the unit's centre
     * should reach, at the unit's current speed of {@code millis}.
     * Call play() on the FX thread. The unit's x/y follow it, so they always
     * match what is drawn.
     */
    public static Transition walk(MobileEntity unit, Path path, double millis) {
        LineTo end = (LineTo) path.getElements().get(path.getElements().size() - 1);
        return new Walk(unit, end.getX(), end.getY(), millis);
    }

    /** JavaRA advances its world one tick per JavaFX frame. */
    private static final double JAVARA_TICKS_PER_SECOND = 60;

    /**
     * How long the move along {@code path} takes, from where the unit is now
     * to the end point its centre should reach. Fliers use JavaRA's own
     * cruise speed (pixels per tick); ground units keep COC's original
     * pace of {@code getMoveSpeed()} pixels per 400 ms.
     */
    public static double travelMillis(MobileEntity unit, Path path) {
        LineTo end = (LineTo) path.getElements().get(path.getElements().size() - 1);
        ImageView view = unit.getImageView();
        Bounds b = view.getLayoutBounds();
        double distance = Math.hypot(end.getX() - b.getCenterX(), end.getY() - b.getCenterY());
        double pixelsPerSecond = unit instanceof EntityAircraft aircraft
                ? aircraft.getFlySpeed() * JAVARA_TICKS_PER_SECOND
                : unit.getMoveSpeed() * 1000.0 / 400.0;
        return Math.max(1, distance / pixelsPerSecond * 1000.0);
    }

    /** Turns an infantry unit to look at a point (parent coordinates). */
    public static void face(MobileEntity unit, double x, double y) {
        Sheet sheet = Sheet.of(unit);
        if (sheet == null) {
            return;
        }
        ImageView view = unit.getImageView();
        Point2D c = center(view);
        int facing = facing(x - c.getX(), y - c.getY());
        view.getProperties().put(FACING_KEY, facing);
        view.setImage(sheet.stand(facing));
    }

    /** Where a shot from this unit starts: its hand, or its body if unknown. */
    public static Point2D hand(MobileEntity unit) {
        ImageView view = unit.getImageView();
        Sheet sheet = Sheet.of(unit);
        if (sheet == null) {
            Bounds b = view.getBoundsInLocal();
            return view.localToParent(b.getCenterX(), b.getMinY() + b.getHeight() * 0.4);
        }
        Object f = view.getProperties().get(FACING_KEY);
        int facing = f instanceof Integer i ? i : 0;
        double[] hand = sheet.hand(facing);
        Bounds b = view.getLayoutBounds();
        return view.localToParent(
                b.getMinX() + hand[0] * b.getWidth() / sheet.frameW,
                b.getMinY() + hand[1] * b.getHeight() / sheet.frameH);
    }

    /** Sprite facing for a screen direction: 0 = north, counting counter-clockwise in 8 steps. */
    static int facing(double dx, double dy) {
        double ccwFromNorth = Math.toDegrees(Math.atan2(-dx, -dy));
        return (int) Math.round(((ccwFromNorth + 360) % 360) / 45.0) % 8;
    }

    private static Point2D center(ImageView view) {
        Bounds b = view.getBoundsInParent();
        return new Point2D(b.getCenterX(), b.getCenterY());
    }

    private static final class Walk extends Transition {
        private final MobileEntity unit;
        private final ImageView view;
        private final double endCx;
        private final double endCy;
        private final Sheet sheet;
        private final double millis;
        private final boolean waddles;
        private double fromX = Double.NaN;
        private double fromY;
        private double toX;
        private double toY;
        private int facing;

        Walk(MobileEntity unit, double endCx, double endCy, double millis) {
            this.unit = unit;
            this.view = unit.getImageView();
            this.endCx = endCx;
            this.endCy = endCy;
            this.millis = Math.max(1, millis);
            this.sheet = Sheet.of(unit);
            // fliers stay level: only units on foot waddle
            boolean flier = unit instanceof DefBalloon || unit instanceof GoblinBalloon || unit instanceof Dragon;
            this.waddles = !flier;
            setCycleDuration(Duration.millis(this.millis));
            // fliers speed up and slow down instead of starting and stopping dead
            setInterpolator(flier ? Interpolator.EASE_BOTH : Interpolator.LINEAR);
        }

        private void begin() {
            // read the start on the FX thread, when the move really begins
            Bounds b = view.getLayoutBounds();
            fromX = view.getX();
            fromY = view.getY();
            toX = endCx - b.getWidth() / 2;
            toY = endCy - b.getHeight() / 2;
            facing = facing(toX - fromX, toY - fromY);
            view.getProperties().put(FACING_KEY, facing);
        }

        @Override
        protected void interpolate(double frac) {
            if (Double.isNaN(fromX)) {
                begin();
            }
            view.setX(fromX + (toX - fromX) * frac);
            view.setY(fromY + (toY - fromY) * frac);
            double elapsed = frac * millis;
            if (frac >= 1.0) {
                if (waddles) {
                    view.setRotate(0);
                }
                if (sheet != null) {
                    view.setImage(sheet.stand(facing));
                }
            } else if (sheet != null) {
                view.setImage(sheet.run(facing, (int) (elapsed / RUN_FRAME_MS)));
            } else if (waddles) {
                // no walk frames: a waddle
                view.setRotate(Math.sin(elapsed / 160.0 * Math.PI) * 6);
            }
        }
    }

    /** The run and stand frames of a Red Alert infantry sprite sheet. */
    private static final class Sheet {
        private static final HashMap<String, Sheet> CACHE = new HashMap<>();
        /** Standard infantry layout: stand at 0 (8 facings), run at 16 (8 facings x 6 frames). */
        private static final int RUN_START = 16;
        private static final int RUN_LENGTH = 6;

        final double frameW;
        final double frameH;
        private final Image[] stand = new Image[8];
        private final Image[][] run = new Image[8][RUN_LENGTH];
        /** Hand position per facing, in sprite-frame pixels. */
        private final double[][] hands;

        private Sheet(ShpTexture tex, double[][] hands) {
            this.hands = hands;
            BufferedImage first = tex.getAsImage(0, null);
            frameW = first.getWidth();
            frameH = first.getHeight();
            for (int f = 0; f < 8; f++) {
                stand[f] = SwingFXUtils.toFXImage(tex.getAsImage(f, null), null);
                for (int i = 0; i < RUN_LENGTH; i++) {
                    run[f][i] = SwingFXUtils.toFXImage(
                            tex.getAsImage(RUN_START + f * RUN_LENGTH + i, null), null);
                }
            }
        }

        static Sheet of(MobileEntity unit) {
            String shp;
            double[][] hands;
            if (unit instanceof Wizard) {
                shp = "e3.shp";
                // measured on the standing frames
                hands = new double[][]{{28, 12}, {21, 12}, {22, 12}, {23, 13.5},
                        {24.5, 13.5}, {23, 13.5}, {27, 12}, {27, 12}};
            } else if (unit instanceof EntityGrenadeTrooper) {
                shp = "e2.shp";
                hands = new double[][]{{22, 13.5}, {22, 13.5}, {25, 13.5}, {26, 13.5},
                        {24, 13.5}, {23.5, 13.5}, {25, 13.5}, {27, 13.5}};
            } else if (unit instanceof Barbarian) {
                shp = "e1.shp";
                hands = null;
            } else {
                return null;
            }
            synchronized (CACHE) {
                Sheet sheet = CACHE.get(shp);
                if (sheet == null) {
                    ShpTexture tex = ResourceManager.getInstance().getInfantryTexture(shp);
                    if (tex == null || tex.numImages < RUN_START + 8 * RUN_LENGTH) {
                        return null;
                    }
                    sheet = new Sheet(tex, hands);
                    CACHE.put(shp, sheet);
                }
                return sheet;
            }
        }

        Image stand(int facing) {
            return stand[facing & 7];
        }

        Image run(int facing, int frame) {
            return run[facing & 7][Math.floorMod(frame, RUN_LENGTH)];
        }

        double[] hand(int facing) {
            return hands == null ? new double[]{frameW / 2, frameH * 0.32} : hands[facing & 7];
        }
    }
}
