package test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.combat.Projectile;
import cr0s.javara.combat.Weapon;
import cr0s.javara.combat.weapon.WeaponDragon;
import cr0s.javara.combat.weapon.WeaponSCUD;
import cr0s.javara.entity.infantry.EntityRifleTrooper;
import cr0s.javara.entity.infantry.EntityRocketTrooper;
import cr0s.javara.gameplay.Team;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.order.Target;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;

/** Rockets and V2 missiles are drawn where they are, pointing the way they fly. */
public class MissileHeadingTest {
    @BeforeClass
    public static void startJavaFx() {
        FxTestSupport.ensureStarted();
    }

    @AfterClass
    public static void stopJavaFx() {
        FxTestSupport.shutdown();
    }

    private void checkFlight(Weapon weapon) {
        World world = new World("forest-path");
        AIPlayer me = new AIPlayer(world, "NormalAI", Alignment.SOVIET, Color.RED);
        AIPlayer enemy = new AIPlayer(world, "NormalAI", Alignment.ALLIED, Color.BLUE);
        me.setTeam(new Team());
        enemy.setTeam(new Team());

        EntityRocketTrooper shooter = new EntityRocketTrooper(new Pos(30, 20));
        shooter.owner = me;
        me.entities.add(shooter);
        shooter.currentFacing = 2; // infantry facing west (8 facings)
        EntityRifleTrooper foe = new EntityRifleTrooper(new Pos(22, 20)); // due west
        foe.owner = enemy;
        enemy.entities.add(foe);

        String name = weapon.getClass().getSimpleName();
        Projectile p = weapon.createProjectile(shooter.currentFacing, shooter.getPosition(), shooter,
                foe.getPosition(), new Target(foe));
        assertNotNull(name, p);
        p.owner = me;
        me.entities.add(p);
        StackPane node = p.renderEntity();
        assertNotNull(name + " drawn", node);
        ImageView view = (ImageView) node.getChildren().get(0);

        double startX = view.getX();
        for (int i = 0; i < 4; i++) {
            p.updateEntity(16);
        }
        assertEquals(name + " uses 32 facings", 32, p.numFacings);
        // West is facing 8 of 32; a V2 climbing its arc tilts up a step on screen.
        assertTrue(name + " heading west, was " + p.currentFacing, Math.abs(p.currentFacing - 8) <= 1);
        assertEquals(name + " sprite frame matches its heading", p.currentFacing, p.shownFrameIndex());
        assertTrue(name + " picture moves west with it: " + startX + " -> " + view.getX(), view.getX() < startX - 5);
        double drawnCenterX = view.getX() + view.getImage().getWidth() / 2;
        assertEquals(name + " picture is where the projectile is", p.pos.getX(), drawnCenterX, 1.0);
    }

    @Test
    public void rocketPointsAndMovesWest() {
        checkFlight(new WeaponDragon());
    }

    @Test
    public void v2PointsAndMovesWest() {
        checkFlight(new WeaponSCUD());
    }
}
