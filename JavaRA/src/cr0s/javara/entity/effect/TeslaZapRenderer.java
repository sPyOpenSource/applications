package cr0s.javara.entity.effect;

import cr0s.javara.combat.Projectile;
import cr0s.javara.entity.IEffect;
import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.order.Target;
import cr0s.javara.render.World;
import cr0s.javara.resources.ResourceManager;
import cr0s.javara.util.Log;
import cr0s.javara.util.Pos;
import cr0s.javara.util.SpriteSheet;
import java.util.ArrayList;
import java.util.List;

import javafx.geometry.Rectangle2D;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;

public class TeslaZapRenderer extends Projectile implements IEffect {
    private static final Log LOG = Log.of(TeslaZapRenderer.class);

    private static SpriteSheet tex;

    /**
     * Steps of 8 px along the bolt: {dx, dy, frame}. litning.shp has
     * 4 bright frames (0 "\\", 1 "-", 2 "|", 3 "/") then the same 4 dim.
     */
    static final int[][] STEPS = {
	{  8,  8, 0 }, { -8, -8, 0 },
	{  8,  0, 1 }, { -8,  0, 1 },
	{  0,  8, 2 }, {  0, -8, 2 },
	{ -8,  8, 3 }, {  8, -8, 3 },
    };

    private static final int FRAME_SIZE = 24;
    /** Sprites one bolt may use; a zap over Tesla range needs well under this. */
    public static final int MAX_SPRITES = 160;
    /** Ticks between re-drawing the bolt's jagged path, so it crackles. */
    private static final int FLICKER_TICKS = 2;

    static {
	tex = new SpriteSheet(ResourceManager.getInstance().getConquerTexture("litning.shp").getAsCombinedImage(null), FRAME_SIZE, FRAME_SIZE);
    }

    private int timeUntilRemove = 10; // in ticks
    private int flickerTicks = FLICKER_TICKS;
    private final Target guided;
    private boolean isBright;
    private final List<ImageView> sprites = new ArrayList<>();

    public TeslaZapRenderer(EntityActor srcActor, Pos srcPos, Pos passivePos,
	    EntityActor targetActor, int width, int height, boolean isBright) {
	this(srcActor, srcPos, passivePos, targetActor, width, height);
	this.isBright = isBright;
    }

    public TeslaZapRenderer(EntityActor srcActor, Pos srcPos, Pos passivePos,
	    EntityActor targetActor, int width, int height) {
	super(srcActor, srcPos, passivePos, targetActor, width, height);
	this.guided = new Target(this.guidedTarget);
    }

    @Override
    public void updateEntity(long delta) {
	if (--timeUntilRemove <= 0) {
	    this.setDead();
	    return;
	}
	if (--this.flickerTicks <= 0) {
	    this.flickerTicks = FLICKER_TICKS;
	    this.layOutBolt();
	}
    }

    public static float getRandom(float from, float to) {
	return (float) (from + Math.random() * (to - from));
    }

    private Pos targetPos() {
	return this.guided.isValidFor(this.sourceActor) ? this.guidedTarget.getPosition() : this.passiveTargetPos;
    }

    @Override
    public StackPane renderEntity() {
	// A fixed pool of sprites: the bolt is re-laid on them as it flickers.
	StackPane pane = new StackPane();
	if (this.sprites.isEmpty() && tex != null && tex.getImage() != null) {
	    for (int i = 0; i < MAX_SPRITES; i++) {
		ImageView v = new ImageView(tex.getImage().getImage());
		v.setVisible(false);
		v.setMouseTransparent(true);
		v.setViewOrder(-1.5); // above units and buildings, below aircraft
		this.sprites.add(v);
	    }
	}
	pane.getChildren().addAll(this.sprites);
	this.layOutBolt();
	return pane;
    }

    /** Picks a new jagged path and puts the sprites along it. */
    private void layOutBolt() {
	Pos to = this.targetPos();
	if (this.sourcePos == null || to == null) {
	    return;
	}
	List<int[]> placed = new ArrayList<>();
	double displace = Math.min(50, Math.max(12, this.sourcePos.distanceTo(to) / 4));
	this.wander(this.sourcePos, to, displace, 5.0, placed);

	int frameBase = this.isBright ? 0 : 4;
	for (int i = 0; i < this.sprites.size(); i++) {
	    ImageView v = this.sprites.get(i);
	    if (i >= placed.size()) {
		v.setVisible(false);
		continue;
	    }
	    int[] p = placed.get(i);
	    v.setViewport(new Rectangle2D(0, (p[2] + frameBase) * FRAME_SIZE, FRAME_SIZE, FRAME_SIZE));
	    v.setX(p[0] - FRAME_SIZE / 2.0);
	    v.setY(p[1] - FRAME_SIZE / 2.0);
	    v.setVisible(true);
	}
    }

    /** Midpoint displacement: splits the line into jagged segments, then walks each one. */
    private void wander(Pos from, Pos to, double displace, double detail, List<int[]> out) {
	if (displace < detail) {
	    this.walk(from, to, out);
	    return;
	}
	double midX = (to.getX() + from.getX()) * 0.5 + (Math.random() - 0.5) * displace;
	double midY = (to.getY() + from.getY()) * 0.5 + (Math.random() - 0.5) * displace;
	Pos mid = new Pos(midX, midY);
	this.wander(from, mid, displace * 0.5, detail, out);
	this.wander(mid, to, displace * 0.5, detail, out);
    }

    /**
     * Steps 8 px at a time toward {@code to}, recording a sprite centred on
     * each step. Stops once no step gets closer, so it can never circle the
     * target (it used to, until it hit the sprite limit).
     */
    public static void walk(Pos from, Pos to, List<int[]> out) {
	double x = from.getX(), y = from.getY();
	double dist = sq(to.getX() - x, to.getY() - y);
	while (out.size() < MAX_SPRITES) {
	    int[] best = null;
	    double bestDist = dist;
	    for (int[] step : STEPS) {
		double d = sq(to.getX() - (x + step[0]), to.getY() - (y + step[1]));
		if (d < bestDist) {
		    best = step;
		    bestDist = d;
		}
	    }
	    if (best == null) {
		return; // within half a step of the target
	    }
	    out.add(new int[] { (int) Math.round(x + best[0] / 2.0), (int) Math.round(y + best[1] / 2.0), best[2] });
	    x += best[0];
	    y += best[1];
	    dist = bestDist;
	}
    }

    private static double sq(double dx, double dy) {
	return dx * dx + dy * dy;
    }

    /** Sprites currently shown, for tests. */
    public int visibleSprites() {
	int n = 0;
	for (ImageView v : this.sprites) {
	    if (v.isVisible()) {
		n++;
	    }
	}
	return n;
    }
}
