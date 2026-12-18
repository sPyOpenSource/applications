package cr0s.javara.entity.effect;

import cr0s.javara.entity.Entity;
import cr0s.javara.entity.IEffect;
import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.resources.ResourceManager;
import cr0s.javara.resources.ShpTexture;
import cr0s.javara.util.Pos;
import cr0s.javara.util.SpriteSheet;
import javafx.geometry.Rectangle2D;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;

public class SmokeOnUnit extends Entity implements IEffect {

    private SpriteSheet tex;
    private EntityActor parentUnit;
    // Burns for as long as the unit stays badly damaged (below half HP).
    public static final int TICKS_PER_FRAME = 2;
    // smoke_m.shp: frames 49..90 are the looping "burning" part of the puff.
    private static final int LOOP_START = 49;
    private static final int LOOP_LENGTH = 42;

    private int frameIndex = 0;
    private int maxFrames;
    private int ticks = TICKS_PER_FRAME;
    private int width, height;
    private double offsetX, offsetY;
    private int startFrame;
    private ImageView view;
    
    public SmokeOnUnit(EntityActor parentUnit, String texture) {
	this(parentUnit, texture, 0, 0);
    }

    /** Smoke or fire pinned to the parent at an offset from its position. */
    public SmokeOnUnit(EntityActor parentUnit, String texture, double offsetX, double offsetY) {
	this(parentUnit.getPosition(), 24, 24);
	
	this.parentUnit = parentUnit;
	this.offsetX = offsetX;
	this.offsetY = offsetY;
	
	ShpTexture t = ResourceManager.getInstance().getConquerTexture(texture);
	this.width = t.width;
	this.height = t.height;
	// Fall back to the whole sheet if this .shp is shorter than expected.
	if (t.numImages >= LOOP_START + LOOP_LENGTH) {
	    this.startFrame = LOOP_START;
	    this.maxFrames = LOOP_LENGTH;
	} else {
	    this.startFrame = 0;
	    this.maxFrames = Math.max(1, t.numImages);
	}
	
	this.frameIndex = 0;
	
	this.tex = new SpriteSheet(t.getAsCombinedImage(null), t.width, t.height);
    }
    
    public SmokeOnUnit(Pos pos,
	float aSizeWidth, float aSizeHeight) {
	super(pos, aSizeWidth, aSizeHeight);
    }

    @Override
    public void updateEntity(long delta) {
	if (this.parentUnit.isDead() || this.parentUnit.getHp() >= this.parentUnit.getMaxHp() / 2) {
	    this.setDead();
	    return;
	}
	
	if (--this.ticks <= 0) {
	    this.ticks = this.TICKS_PER_FRAME;
	    
	    this.frameIndex = (this.frameIndex + 1) % this.maxFrames;
	}
	
	if (this.view != null) {
	    // Animate in place and follow the damaged unit as it moves.
	    this.view.setViewport(new Rectangle2D(0, (this.startFrame + this.frameIndex) * this.height, this.width, this.height));
	    this.placeOnParent();
	}
    }

    @Override
    public StackPane renderEntity() {
	this.view = this.tex.getSubImage(0, this.startFrame + this.frameIndex);
	this.placeOnParent();
        StackPane combined = new StackPane();
        combined.getChildren().add(this.view);
        return combined;
    }

    private void placeOnParent() {
	Pos p = this.parentUnit.getPosition();
	this.view.setX(p.getX() + this.offsetX - this.width / 2);
	this.view.setY(p.getY() + this.offsetY - this.height / 2);
    }

    @Override
    public boolean shouldRenderedInPass(int passNum) {
	// Fire on a building is drawn over it, like explosions.
	if (this.parentUnit instanceof cr0s.javara.entity.building.EntityBuilding) {
	    return passNum == 1;
	}
	return this.parentUnit.shouldRenderedInPass(passNum);
    }

}
