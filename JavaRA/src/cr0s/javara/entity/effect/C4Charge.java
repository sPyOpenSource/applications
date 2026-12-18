package cr0s.javara.entity.effect;

import cr0s.javara.combat.Projectile;
import cr0s.javara.combat.Warhead;
import cr0s.javara.entity.IEffect;
import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.util.Pos;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;

/**
 * A C4 charge stuck to a building: blinks red while the fuse burns, then
 * explodes and damages the building it was planted on.
 */
public class C4Charge extends Projectile implements IEffect {
    /** Fuse length in ticks (about 2 seconds). */
    public static final int FUSE_TICKS = 60;
    private static final int BLINK_TICKS = 8;

    private int fuse = FUSE_TICKS;
    private boolean detonated;
    private Circle light;

    public C4Charge(EntityActor srcActor, Pos srcPos, Pos targetPos, EntityActor target) {
	super(srcActor, srcPos, targetPos, target, 6, 6);
	// This Projectile constructor doesn't keep the target; the charge needs it.
	this.guidedTarget = target;
    }

    /** Where the charge sits: on the building, or where it was when it went away. */
    private Pos chargePos() {
	return (this.guidedTarget != null && !this.guidedTarget.isDead())
		? this.guidedTarget.getPosition() : this.passiveTargetPos;
    }

    @Override
    public void updateEntity(long delta) {
	if (this.detonated) {
	    return;
	}
	if (this.light != null) {
	    // Blink faster as the fuse runs down.
	    int period = this.fuse < FUSE_TICKS / 3 ? BLINK_TICKS / 2 : BLINK_TICKS;
	    this.light.setVisible((this.fuse / period) % 2 == 0);
	    Pos p = this.chargePos();
	    this.light.setCenterX(p.getX());
	    this.light.setCenterY(p.getY());
	}
	if (--this.fuse <= 0) {
	    this.detonate();
	}
    }

    /** Blows up: destroys the building it was planted on. */
    public void detonate() {
	if (this.detonated) {
	    return;
	}
	this.detonated = true;
	Pos p = this.chargePos();
	if (this.guidedTarget != null && !this.guidedTarget.isDead() && this.weapon != null) {
	    for (Warhead wh : this.weapon.warheads) {
		if (wh.getEffectivenessFor(this.guidedTarget) > 0) {
		    this.guidedTarget.giveDamage(this.sourceActor, wh.damage * wh.getEffectivenessFor(this.guidedTarget) / 100, wh);
		}
	    }
	}
	if (this.owner != null && this.owner.world != null && this.weapon != null && !this.weapon.warheads.isEmpty()) {
	    Warhead wh = this.weapon.warheads.get(0);
	    if (wh.explosion != null && !wh.explosion.isEmpty()) {
		this.owner.world.spawnExplosionAt(p, wh.explosion);
	    }
	    if (wh.impactSound != null && !wh.impactSound.isEmpty()) {
		cr0s.javara.resources.SoundManager.getInstance().playSfxAt(wh.impactSound, p);
	    }
	}
	this.setDead();
	if (this.owner != null) {
	    this.owner.entities.remove(this);
	}
    }

    public int getFuse() {
	return this.fuse;
    }

    @Override
    public StackPane renderEntity() {
	Pos p = this.chargePos();
	this.light = new Circle(p.getX(), p.getY(), 3, Color.RED);
	this.light.setStroke(Color.DARKRED);
	this.light.setMouseTransparent(true);
	this.light.setViewOrder(-1.5); // drawn above the building
	StackPane pane = new StackPane();
	pane.getChildren().add(this.light);
	return pane;
    }
}
