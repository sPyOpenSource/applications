package cr0s.javara.entity.aircraft;

import cr0s.javara.combat.Armament;
import cr0s.javara.combat.attack.AttackBase;
import cr0s.javara.combat.attack.AutoTarget;
import cr0s.javara.combat.attack.ICanAttack;
import cr0s.javara.combat.weapon.WeaponDragon;
import cr0s.javara.entity.Entity;
import cr0s.javara.entity.IHaveCost;
import cr0s.javara.order.InputAttributes;
import cr0s.javara.order.Order;
import cr0s.javara.order.OrderTargeter;
import cr0s.javara.order.Target;
import cr0s.javara.util.Pos;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;

public class Dragon extends EntityAircraft implements IHaveCost, ICanAttack {
    private final AttackAircraft attack;
    /** Index into the sprite list: 0 left, 1 attack left, 2 right, 3 attack right. */
    private int spriteIndex = -1;
    private boolean facingLeft = true;
    private final AutoTarget autoTarget;
    
    public Dragon(Pos x) {
	super(x, 120, 120);
	setHp(3000);
	setMaxHp(3000);
	setDamagePerSecond(300);
	setImageViews(
		"assets/gif/dragonL.gif",
		"assets/gif/dragon_attackL.gif",
		"assets/gif/dragonR.gif",
		"assets/gif/dragon_attackR.gif"
	);
	name = "dragon";

	// Attack setup - dragon breathes fire on ground targets
	this.attack = new AttackAircraft(this, 35);
	Armament arma = new Armament(this, new WeaponDragon());
	arma.addBarrel(new Pos(0, 0), 0);
	this.attack.addArmament(arma);

	this.autoTarget = new AutoTarget(this, this.attack);

	this.ordersList.addAll(this.attack.getOrders());
    }

    @Override
    public void updateEntity(long delta) {
	super.updateEntity(delta);

	if (this.attack != null) {
	    this.attack.update(delta);
	    if (this.autoTarget != null) {
		this.autoTarget.update(delta);
	    }
	}
    }

    /**
     * The art only has a left and a right view. Pick the one matching the
     * flight direction, with some slack so a mostly vertical flight does not
     * flicker between them, and the fire-breathing view while attacking.
     */
    @Override
    protected void updateSprite() {
	super.updateSprite();
	if (getImageView() == null || getImages().size() < 4) {
	    return;
	}
	double dx = Math.cos(getHeading());
	if (dx < -0.25) {
	    this.facingLeft = true;
	} else if (dx > 0.25) {
	    this.facingLeft = false;
	}
	int idx = (this.facingLeft ? 0 : 2) + ((this.attack != null && this.attack.isAttacking) ? 1 : 0);
	if (idx != this.spriteIndex) {
	    this.spriteIndex = idx;
	    getImageView().setImage(getImages().get(idx));
	}
    }

    @Override
    public double getTurnRateDegrees() {
	return 5.0;
    }

    @Override
    protected boolean loitersWhenIdle() {
	return true;
    }

    @Override
    public float getMoveSpeed(){ return 0.6f; } // 14 ticks per cell: big and heavy, a bit slower than a heavy tank    
    @Override
    public int getMinimumEnoughRange(){ return 4; }
    @Override
    public boolean canEnterCell(cr0s.javara.util.Pos cellPos){ return true; }   
    @Override
    public int getWaitAverageTime(){ return 2; }
    @Override
    public int getWaitSpreadTime(){ return 2; }
    @Override
    public StackPane renderEntity(){ 
	if(getImageView() == null){
	    setImageView(new ImageView(getImages().get(0)));
	    this.spriteIndex = -1;
	    updateSprite();
	}
	StackPane combined = new StackPane();
	combined.getChildren().add(getImageView());
	return combined; 
    }

    @Override
    public int getBuildingCost() {
	// 3000 HP and 300 DPS: priced above the heaviest ground units (1150).
	return 1500;
    }

    @Override
    public Order issueOrder(Entity self, OrderTargeter targeter, Target target, InputAttributes ia) {
	if (super.issueOrder(self, targeter, target, ia) == null) {
	    return this.attack.issueOrder(self, targeter, target, ia);
	}

	this.attack.cancelAttack();

	return super.issueOrder(self, targeter, target, ia);
    }

    @Override
    public void resolveOrder(Order order) {
	if (order.orderString.equals("Attack") || order.orderString.equals("Stop")) {
	    this.attack.resolveOrder(order);
	} else {
	    super.resolveOrder(order);
	}
    }

    @Override
    public AttackBase getAttackStrategy() {
	return this.attack;
    }
}
