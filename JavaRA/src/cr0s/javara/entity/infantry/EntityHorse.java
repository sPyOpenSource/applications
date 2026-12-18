package cr0s.javara.entity.infantry;

import cr0s.javara.combat.Armament;
import cr0s.javara.combat.attack.AttackBase;
import cr0s.javara.combat.attack.AttackFrontal;
import cr0s.javara.combat.attack.AutoTarget;
import cr0s.javara.combat.attack.ICanAttack;
import cr0s.javara.combat.weapon.WeaponLance;

import cr0s.javara.entity.IHaveCost;
import cr0s.javara.entity.ISelectable;
import cr0s.javara.entity.building.soviet.EntityBarracks;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.render.EntityBlockingMap.SubCell;
import cr0s.javara.render.Sequence;
import cr0s.javara.resources.ResourceManager;
import cr0s.javara.util.Pos;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;

/**
 * Horse - a mounted knight: fast cavalry that charges enemy infantry with a
 * lance. High speed but moderate health, cheap to train and best used in
 * groups to swarm targets. Requires a Barracks to build.
 */
public class EntityHorse extends EntityInfantry implements ISelectable, IHaveCost, ICanAttack {

    private final int BUILD_COST = 75;

    /** On-screen size of the knight art (horse2.png faces right). */
    static final double KNIGHT_W = 40, KNIGHT_H = 33;
    /** Ticks of the lance thrust: lunge forward, then pull back. */
    static final int LUNGE_TICKS = 10;
    /** How far the knight lunges at the target, in pixels. */
    static final double LUNGE_PX = 8;

    private Armament lance;
    private int lungeTicks;
    private double lungeDx, lungeDy;
    private boolean facingLeft;
    private boolean lungedThisThrust;

    public EntityHorse(Pos pos) {
	this(pos, SubCell.CENTER);
    }

    public EntityHorse(Pos pos,
	    SubCell sub) {
	super(pos, sub);

	this.texture = ResourceManager.getInstance().getInfantryTexture("e1.shp");

	this.setMaxHp(60);
	this.setHp(60);

	this.unitProductionAlingment = Alignment.SOVIET;
	this.requiredToBuild.add(EntityBarracks.class);

	this.currentFrame = 0;

	this.standSequence = new Sequence(texture, 0, 8, 0, 0, null);
	this.runSequence = new Sequence(texture, 16, 8, 6, 2, null);
	this.runSequence.setIsLoop(true);

	this.attackingSequence = new Sequence(texture, 64, 8, 8, 2, null);

	this.idleSequences.add(new Sequence(texture, 256, 0, 16, 2, null));
	this.idleSequences.add(new Sequence(texture, 272, 0, 16, 2, null));

	this.deathSequences.add(new Sequence(texture, 288, 0, 8, 2, null));
	this.deathSequences.add(new Sequence(texture, 296, 0, 8, 2, null));
	this.deathSequences.add(new Sequence(texture, 304, 0, 8, 2, null));
	this.deathSequences.add(new Sequence(texture, 312, 0, 12, 2, null));
	this.deathSequences.add(new Sequence(texture, 324, 0, 18, 2, null));
	this.deathSequences.add(new Sequence(electro, 0, 14, 0, 1, null));

	this.attack = new AttackFrontal(this);
	this.lance = new Armament(this, new WeaponLance());
	this.lance.name = "lance";
	this.lance.addBarrel(new Pos(0.0, 0.0, 0.0), 0);
	this.attack.addArmament(this.lance);

	setImageViews("assets/png/horse2.png");

	this.ordersList.addAll(this.attack.getOrders());
	this.autoTarget = new AutoTarget(this, this.attack);

	this.setName("horse");
    }

    @Override
    public void updateEntity(long delta) {
	super.updateEntity(delta);

	// One lunge toward the target per thrust of the lance.
	if (this.lance.isReloading()) {
	    if (!this.lungedThisThrust) {
		this.lungedThisThrust = true;
		this.startLunge();
	    }
	} else {
	    this.lungedThisThrust = false;
	}
	this.updateKnightSprite();
    }

    private void startLunge() {
	this.lungeTicks = LUNGE_TICKS;
	double dx = 0, dy = 0;
	if (this.attack.lastTarget != null && this.attack.lastTarget.centerPosition() != null) {
	    Pos t = this.attack.lastTarget.centerPosition();
	    dx = t.getX() - this.getPosition().getX();
	    dy = t.getY() - this.getPosition().getY();
	}
	double len = Math.hypot(dx, dy);
	if (len < 1) {
	    dx = this.facingLeft ? -1 : 1;
	    dy = 0;
	    len = 1;
	}
	this.lungeDx = dx / len;
	this.lungeDy = dy / len;
    }

    /** Knight art instead of the infantry frames, flipped to the way it faces, with the lance lunge. */
    private void updateKnightSprite() {
	ImageView v = getImageView();
	if (v == null || getImages().isEmpty()) {
	    return;
	}
	if (v.getImage() != getImages().get(0)) {
	    v.setImage(getImages().get(0));
	}
	v.setViewport(null);
	v.setPreserveRatio(false);
	v.setFitWidth(KNIGHT_W);
	v.setFitHeight(KNIGHT_H);

	// Facings count anticlockwise from north; the first half (towards
	// west) faces left. Straight north or south keeps the last side.
	int n = this.getMaxFacings();
	int f = Math.floorMod(this.currentFacing, n);
	if (f != 0 && f != n / 2) {
	    this.facingLeft = f < n / 2;
	}
	v.setScaleX(this.facingLeft ? -1 : 1);

	// Thrust out for the first half, back for the second.
	double reach = 0;
	if (this.lungeTicks > 0) {
	    int t = LUNGE_TICKS - this.lungeTicks;
	    reach = LUNGE_PX * (t < LUNGE_TICKS / 2 ? t / (LUNGE_TICKS / 2.0) : this.lungeTicks / (LUNGE_TICKS / 2.0));
	    this.lungeTicks--;
	}
	// Centre the art where the 50x39 infantry frame would be.
	v.setTranslateX((50 - KNIGHT_W) / 2 + this.lungeDx * reach);
	v.setTranslateY((39 - KNIGHT_H) - 2 + this.lungeDy * reach);
    }

    @Override
    public StackPane renderEntity() {
	StackPane pane = super.renderEntity();
	this.updateKnightSprite();
	return pane;
    }

    /** Pixels the knight is currently pushed toward its target (for tests). */
    public double getLungeOffset() {
	ImageView v = getImageView();
	return v == null ? 0 : Math.hypot(v.getTranslateX() - (50 - KNIGHT_W) / 2, v.getTranslateY() - ((39 - KNIGHT_H) - 2));
    }

    public boolean isFacingLeft() {
	return this.facingLeft;
    }

    @Override
    public float getMoveSpeed() {
	return 1.7f;
    }

    @Override
    public int getMinimumEnoughRange() {
	return 1;
    }

    @Override
    public int getWaitAverageTime() {
	return 30;
    }

    @Override
    public int getWaitSpreadTime() {
	return 8;
    }

    @Override
    public int getRevealingRange() {
	return 5;
    }

    @Override
    public void select() {
	this.isSelected = true;
    }

    @Override
    public void cancelSelect() {
	this.isSelected = false;
    }

    @Override
    public boolean isSelected() {
	return this.isSelected;
    }

    @Override
    public int getBuildingCost() {
	return BUILD_COST;
    }

    @Override
    public AttackBase getAttackStrategy() {
	return this.attack;
    }
}
