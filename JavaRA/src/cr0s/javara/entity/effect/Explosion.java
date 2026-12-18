package cr0s.javara.entity.effect;

import cr0s.javara.entity.Entity;
import cr0s.javara.entity.IEffect;
import cr0s.javara.resources.ResourceManager;
import cr0s.javara.resources.ShpTexture;
import cr0s.javara.util.Pos;
import cr0s.javara.util.SpriteSheet;
import javafx.geometry.Rectangle2D;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;

public class Explosion extends Entity implements IEffect {

    private SpriteSheet tex;
    private int frameIndex = 0;
    // The game runs at ~60 ticks a second; 3 ticks a frame keeps a hit or a
    // blast on screen long enough to be seen (about 0.5-1 s per sheet).
    public static final int TICKS_PER_FRAME = 3;
    private int maxFrames;
    
    private int ticks = TICKS_PER_FRAME;
    private int width, height;
    private ImageView view;
    
    public Explosion(Pos pos, String texture) {
	this(pos, 24, 24);
	
	if (texture != null && !texture.isEmpty()) {
	    ShpTexture t = ResourceManager.getInstance().getConquerTexture(texture);
	    this.width = t.width;
	    this.height = t.height;
	    this.maxFrames = t.numImages;

	    this.tex = new SpriteSheet(t.getAsCombinedImage(null), t.width, t.height);
	} else {
	    this.setDead();
	}
    }
    
    public Explosion(Pos pos,
	    float aSizeWidth, float aSizeHeight) {
	super(pos, aSizeWidth, aSizeHeight);
    }

    @Override
    public void updateEntity(long delta) {
	if (--ticks <= 0) {
	    this.ticks = TICKS_PER_FRAME;
	    
	    this.frameIndex++;
	    
	    if (this.frameIndex >= this.maxFrames) {
		this.frameIndex = 0;
		this.setDead();
	    } else if (this.view != null) {
		// Advance the animation on the node already in the scene graph.
		this.view.setViewport(new Rectangle2D(0, this.frameIndex * this.height, this.width, this.height));
	    }
	}
    }

    @Override
    public StackPane renderEntity() {
	if (this.tex == null) {
	    return null;
	}
	this.view = tex.getSubImage(0, frameIndex);
	// Centre the sprite on the effect position (it used to be drawn at 0,0).
	this.view.setX(this.boundingBox.getX() - this.width / 2);
	this.view.setY(this.boundingBox.getY() - this.height / 2);
        StackPane combined = new StackPane();
        combined.getChildren().add(this.view);
        return combined;
    }

    @Override
    public boolean shouldRenderedInPass(int passNum) {
	return passNum == 1;
    }

}
