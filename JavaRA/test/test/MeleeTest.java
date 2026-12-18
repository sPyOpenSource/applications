package test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.combat.Armament;
import cr0s.javara.entity.infantry.EntityHorse;
import cr0s.javara.entity.infantry.EntityInfantry;
import cr0s.javara.entity.infantry.EntityRifleTrooper;
import cr0s.javara.entity.infantry.EntityEngineer;
import cr0s.javara.gameplay.Team;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.order.Target;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;
import javafx.scene.paint.Color;

/** Soldiers' knives and the knight's lance. */
public class MeleeTest {
    @BeforeClass
    public static void startJavaFx() {
        FxTestSupport.ensureStarted();
    }

    @AfterClass
    public static void stopJavaFx() {
        FxTestSupport.shutdown();
    }

    private World world;
    private AIPlayer me, enemy;

    private void newSides() {
        world = new World("forest-path");
        me = new AIPlayer(world, "NormalAI", Alignment.SOVIET, Color.RED);
        enemy = new AIPlayer(world, "NormalAI", Alignment.ALLIED, Color.BLUE);
        me.setTeam(new Team());
        enemy.setTeam(new Team());
        if (!world.getPlayers().contains(me)) world.getPlayers().add(me);
        if (!world.getPlayers().contains(enemy)) world.getPlayers().add(enemy);
    }

    private <T extends EntityInfantry> T place(T unit, AIPlayer owner) {
        unit.owner = owner;
        owner.entities.add(unit);
        unit.renderEntity();
        return unit;
    }

    @Test
    public void soldierStabsAdjacentEnemyAndHoldsGun() {
        newSides();
        EntityRifleTrooper rifle = place(new EntityRifleTrooper(new Pos(20.0 * 24, 20.0 * 24)), me);
        place(new EntityRifleTrooper(new Pos(20.0 * 24 + 18, 20.0 * 24)), enemy);
        Armament knife = rifle.getKnife();
        assertNotNull("riflemen carry a knife", knife);
        Armament gun = rifle.getAttackStrategy().armaments.get(0);

        boolean stabbed = false;
        for (int i = 0; i < 20 && !stabbed; i++) {
            rifle.updateEntity(16);
            stabbed = knife.isReloading();
        }
        assertTrue("stabs the enemy next to it", stabbed);
        assertTrue("gun held while stabbing", gun.isReloading());
    }

    @Test
    public void noStabAtRange() {
        newSides();
        EntityRifleTrooper rifle = place(new EntityRifleTrooper(new Pos(20.0 * 24, 20.0 * 24)), me);
        place(new EntityRifleTrooper(new Pos(23.0 * 24, 20.0 * 24)), enemy); // 3 cells away
        for (int i = 0; i < 40; i++) {
            rifle.updateEntity(16);
        }
        assertFalse("only stabs at close range", rifle.getKnife().isReloading());
    }

    @Test
    public void nonFightersCarryNoKnife() {
        assertNull(new EntityEngineer(new Pos(1, 1)).getKnife());
        assertNull("the knight has its lance", new EntityHorse(new Pos(1, 1)).getKnife());
    }

    @Test
    public void knightLungesWithLanceAndFlips() {
        newSides();
        EntityHorse knight = place(new EntityHorse(new Pos(20.0 * 24, 20.0 * 24)), me);
        EntityRifleTrooper foe = place(new EntityRifleTrooper(new Pos(20.0 * 24 - 24, 20.0 * 24)), enemy);

        knight.currentFacing = knight.getMaxFacings() / 4; // west
        knight.updateEntity(16);
        assertTrue("faces left when heading west", knight.isFacingLeft());
        knight.currentFacing = knight.getMaxFacings() * 3 / 4; // east
        knight.updateEntity(16);
        assertFalse(knight.isFacingLeft());

        knight.currentFacing = knight.getMaxFacings() / 4; // turn west to face the enemy, as the attack order does
        knight.getAttackStrategy().doAttack(new Target(foe));
        double maxLunge = 0;
        for (int i = 0; i < 12; i++) {
            knight.updateEntity(16);
            maxLunge = Math.max(maxLunge, knight.getLungeOffset());
        }
        assertTrue("lunges toward the target, got " + maxLunge, maxLunge >= 6);
        assertEquals("pulls back after the thrust", 0, knight.getLungeOffset(), 0.5);
    }
}
