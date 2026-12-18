package cr0s.javara.combat;

import cr0s.javara.entity.Entity;
import cr0s.javara.entity.IEffect;
import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.render.Sequence;
import cr0s.javara.resources.ResourceManager;
import cr0s.javara.resources.ShpTexture;
import cr0s.javara.util.Pos;

import javafx.animation.PathTransition;
import javafx.application.Platform;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import javafx.scene.shape.LineTo;
import javafx.scene.shape.MoveTo;
import javafx.scene.shape.Path;
import javafx.util.Duration;

public abstract class Projectile extends Entity implements IEffect {    
    public Weapon weapon;
    public float firepowerModifier = 1.0f;

    public Pos pos, sourcePos;
    public EntityActor sourceActor;

    public Pos passiveTargetPos;
    public EntityActor guidedTarget;

    protected ShpTexture tex;
    protected Sequence projectileSq;

    public int numFacings = 32;
    protected int seqLength = 0;

    private Projectile(Pos pos,
	    float aSizeWidth, float aSizeHeight) {
	super(pos, aSizeWidth, aSizeHeight);
    }

    public Projectile(Pos srcPos, Pos passivePos, EntityActor targetActor, int width, int height) {
	super(srcPos, width, height);

	this.sourcePos = srcPos;
	this.passiveTargetPos = passivePos;
	this.guidedTarget = targetActor;
    }

    public Projectile(EntityActor srcActor, Pos srcPos, Pos passivePos, EntityActor targetActor, int width, int height) {
	super(srcPos, width, height);

	this.sourceActor = srcActor;
	this.sourcePos = srcPos;
	this.passiveTargetPos = passivePos;
    }

    public void initTexture(String textureName, int facings, int len) {
	this.tex = ResourceManager.getInstance().getConquerTexture(textureName);

	if (this.tex != null) {
	    this.numFacings = facings;
	    this.seqLength = len;
	    this.projectileSq = new Sequence(tex, 0, facings, len, 1, null);
	}
    }

    @Override
    public boolean shouldRenderedInPass(int passNum) {
	return passNum == 1;
    }    


    @Override
    public void updateEntity(long delta) {
	if (this.projectileSq != null) {
	    this.projectileSq.update(this.currentFacing);
	}

	//this.posY = this.pos.getY() - this.pos.getZ(); // Z is height above ground
    }

    /** The projectile's picture, kept in step with its position and heading. */
    protected ImageView view;
    private final java.util.HashMap<Integer, javafx.scene.image.Image> frames = new java.util.HashMap<>();

    @Override
    public StackPane renderEntity() {
	if (this.projectileSq == null) {
	    return null;
	}
	// It used to draw one frame at launch (facing 0, north, since the
	// sequence had not been told the facing yet) and slide it in a straight
	// line for a fixed second, whatever the projectile really did.
	this.view = new ImageView();
	this.view.setMouseTransparent(true);
	this.syncView();
	StackPane combined = new StackPane();
	combined.getChildren().add(this.view);
	return combined;
    }

    /** Puts the picture where the projectile is, turned the way it flies. */
    protected void syncView() {
	if (this.view == null || this.projectileSq == null || this.pos == null) {
	    return;
	}
	this.projectileSq.setFacing(this.currentFacing);
	int index = this.projectileSq.imageIndex();
	javafx.scene.image.Image img = this.frames.computeIfAbsent(index, k -> this.projectileSq.render());
	if (this.view.getImage() != img) {
	    this.view.setImage(img);
	}
	this.view.setX(this.pos.getX() - img.getWidth() / 2);
	this.view.setY(this.pos.getY() - this.pos.getZ() - img.getHeight() / 2);
    }

    /** The frame of the projectile's sprite shown now (for tests). */
    public int shownFrameIndex() {
	if (this.projectileSq == null) {
	    return -1;
	}
	this.projectileSq.setFacing(this.currentFacing);
	return this.projectileSq.imageIndex();
    }
}
