package test;

import static org.junit.Assert.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import cr0s.javara.entity.effect.TeslaZapRenderer;
import cr0s.javara.util.Pos;
import javafx.application.Platform;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.Scene;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.Pane;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;

/** The Tesla coil's lightning bolt is drawn and reaches its target. */
public class TeslaZapTest {
    @BeforeClass
    public static void startJavaFx() {
        FxTestSupport.ensureStarted();
    }

    @AfterClass
    public static void stopJavaFx() {
        FxTestSupport.shutdown();
    }

    @Test
    public void walkReachesTargetWithoutCircling() {
        double[][] cases = { { 0, 0, 100, 37 }, { 50, 50, 3, 120 }, { 0, 0, 0, 0 }, { 10, 10, 13, 11 }, { 0, 0, -150, -150 } };
        for (double[] c : cases) {
            List<int[]> out = new ArrayList<>();
            TeslaZapRenderer.walk(new Pos(c[0], c[1]), new Pos(c[2], c[3]), out);
            double len = Math.hypot(c[2] - c[0], c[3] - c[1]);
            assertTrue("sprite count bounded by length, got " + out.size(), out.size() <= len / 8 + 2);
            if (!out.isEmpty()) {
                int[] last = out.get(out.size() - 1);
                assertTrue("ends near the target", Math.hypot(c[2] - last[0], c[3] - last[1]) <= 12);
            }
        }
    }

    @Test
    public void boltIsDrawnFromCoilToTarget() throws Exception {
        Pos from = new Pos(40.0, 40.0);
        Pos to = new Pos(260.0, 150.0);
        TeslaZapRenderer bright = new TeslaZapRenderer(null, from, to, null, 24, 24, true);
        TeslaZapRenderer dim = new TeslaZapRenderer(null, from, to, null, 24, 24, false);
        Pane root = new Pane(new Rectangle(300, 200, Color.rgb(70, 90, 60)));
        for (TeslaZapRenderer z : new TeslaZapRenderer[] { dim, bright }) {
            StackPane p = z.renderEntity();
            root.getChildren().addAll(new ArrayList<>(p.getChildren()));
            assertTrue("bolt has sprites", z.visibleSprites() >= 20);
            assertTrue(z.visibleSprites() < TeslaZapRenderer.MAX_SPRITES);
        }
        bright.updateEntity(16);
        bright.updateEntity(16); // flicker re-lays it
        assertTrue(bright.visibleSprites() >= 20);

        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<WritableImage> img = new AtomicReference<>();
        Platform.runLater(() -> { new Scene(root); img.set(root.snapshot(null, null)); latch.countDown(); });
        latch.await();
        String dir = System.getProperty("zap.snapshot.dir");
        if (dir != null) {
            javax.imageio.ImageIO.write(SwingFXUtils.fromFXImage(img.get(), null), "png", new File(dir, "zap.png"));
        }
    }
}
