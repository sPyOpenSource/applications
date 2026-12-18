package test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import cr0s.javara.render.World;
import cr0s.javara.render.map.ResourcesLayer;
import javafx.scene.image.ImageView;

/** Mined ore thins out on screen and disappears when used up. */
public class ResourceDepletionTest {
    @BeforeClass
    public static void startJavaFx() {
        FxTestSupport.ensureStarted();
    }

    @AfterClass
    public static void stopJavaFx() {
        FxTestSupport.shutdown();
    }

    @Test
    public void oreShrinksThenVanishes() {
        World world = new World("forest-path");
        world.render(); // draws the map once, as GUI does at startup
        ResourcesLayer layer = world.getMap().getResourcesLayer();

        // The densest gold cell on the map that has a picture.
        int bx = -1, by = -1, best = -1;
        for (int x = 1; x < world.getMap().getWidth() - 1; x++) {
            for (int y = 1; y < world.getMap().getHeight() - 1; y++) {
                ResourcesLayer.ResourceCell c = ResourcesLayer.resources[x][y];
                if (c != null && c.type == 1 && layer.getView(x, y) != null && c.density > best) {
                    best = c.density;
                    bx = x;
                    by = y;
                }
            }
        }
        assertTrue("map has gold", bx >= 0);
        assertTrue("dense enough to take several scoops", best > ResourcesLayer.DENSITY_PER_BALE);

        ImageView view = layer.getView(bx, by);
        javafx.scene.Parent parent = view.getParent();
        assertNotNull(parent);
        double frameBefore = view.getViewport().getMinY();

        int scoops = 0;
        while (!layer.isCellEmpty(bx, by)) {
            assertEquals(1, layer.harvestCell(bx, by));
            scoops++;
            if (scoops == 1 && !layer.isCellEmpty(bx, by)) {
                assertNotEquals("ore looks thinner after a scoop", frameBefore, view.getViewport().getMinY(), 0.0);
            }
            assertTrue(scoops < 10);
        }
        assertEquals((best + ResourcesLayer.DENSITY_PER_BALE - 1) / ResourcesLayer.DENSITY_PER_BALE, scoops);
        assertNull("picture dropped", layer.getView(bx, by));
        assertFalse("picture gone from the screen", view.isVisible());
        assertFalse(parent.getChildrenUnmodifiable().contains(view));
        assertEquals(-1, layer.harvestCell(bx, by));
    }
}
