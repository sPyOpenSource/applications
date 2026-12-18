package cr0s.javara.render.map;

import cr0s.javara.main.GUI;
import cr0s.javara.util.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.image.ImageView;
import javafx.scene.layout.Pane;
import javafx.scene.layout.BorderPane;

public class ResourcesLayer {
    public static ResourceCell[][] resources;

    /** Ore density a harvester scoop removes; a full gold cell takes 3 scoops. */
    public static final int DENSITY_PER_BALE = 4;

    /** The picture drawn for each ore cell, so it can shrink and vanish as it's mined. */
    private final ImageView[][] views;
    private final int[][] sheetX;
    private final int[][] sheetY;
    private final TileMap map;
    
    public ResourcesLayer(TileMap aMap) {
	this.map = aMap;
	this.resources = new ResourceCell[this.map.getWidth()][this.map.getHeight()];
	this.views = new ImageView[this.map.getWidth()][this.map.getHeight()];
	this.sheetX = new int[this.map.getWidth()][this.map.getHeight()];
	this.sheetY = new int[this.map.getWidth()][this.map.getHeight()];
    }
    
    int getAdjacentCellsWith(byte t, int i, int j)
    {
	int sum = 0;
	for (int u = -1; u < 2; u++) {
	    for (int v = -1; v < 2; v++) {
		if (resources[i + u][j + v] != null && resources[i + u][j + v].type == t) {
		    ++sum;
		}
	    }
	}
	
	return sum;
    }
    
    public void setInitialDensity() {
	for (int x = 0; x < this.map.getWidth(); x++) {
	    for (int y = 0; y < this.map.getHeight(); y++) {
		ResourceCell cell = resources[x][y];
		
		if (cell != null) {
		    int adjacent = getAdjacentCellsWith(cell.type, x, y);
		    int density = lerp(0, cell.maxDensity, adjacent, 9);
		    
		    cell.density = (byte) (density & 0xFF);
		}
	    }
	}
    }
    
    public static int lerp(int a, int b, int mul, int div )
    {
	return a + (b - a) * mul / div;
    }
    
    public class ResourceCell {
	public ResourceCell (byte aType, byte aVariant) {
	    this.type = aType;
	    this.variant = aVariant;
	    
	    this.density = 0;
	    this.maxDensity = (byte) ((aType == 1) ? 12 : 3);
	}
	
	public byte maxDensity;
	public byte density;
	public byte type;
	public byte variant; 
	
	public String getSpriteName() {
	    if (type == 1) {
		return "gold0" + (this.variant + 1) + ".tem";
	    } else if (type == 2) {
		return "gem0" + (this.variant + 1) + ".tem";
	    }
	    
	    
	    return null;
	}
	
	public int getFrameIndex() {
	    return lerp(0, maxDensity - 1, density - 1, maxDensity);
	}
    }

    public void renderAll(Scene g) {
	// Draw tiles layer
	for (int y = 0; y < this.map.getHeight(); y++) {
	    for (int x = 0; x < this.map.getWidth(); x++) {
		if (x < (int) -GUI.getInstance().getCamera().getTranslateX() / 24 - 1
			|| x > (int) -GUI.getInstance().getCamera().getTranslateX() / 24 + (int) GUI.getInstance().getContainer().getWidth()
			/ 24 + 1) {
		    continue;
		}

		if (y < (int) -GUI.getInstance().getCamera().getTranslateY() / 24 - 1
			|| y > (int) -GUI.getInstance().getCamera().getTranslateY() / 24 + (int) GUI.getInstance().getContainer().getHeight()
			/ 24 + 1) {
		    continue;
		}

		if (GUI.getInstance().getPlayer().getShroud() != null && GUI.getInstance().getPlayer().getShroud().isAreaShrouded(x, y, 2, 2)) {
		    continue;
		}

		if (this.resources[x][y] != null) {
		    byte index = (byte) (this.resources[x][y].getFrameIndex() & 0xFF);
		    
		    Pos sheetPoint = map.getTheater().getShpTexturePoint(this.resources[x][y].getSpriteName());
		    
		    int sX = (int) sheetPoint.getX();
		    int sY = (int) sheetPoint.getY();

		    if (sX != -1 && sY != -1) {
			this.map.getTheater().getSpriteSheet().renderInUse(x * 24, y * 24, sX / 24, (sY / 24) + index);
		    }		    
		}
	    }
	}	
    }
    
    public void renderCell(int x, int y, BorderPane root) {
	if (!isCellEmpty(x, y)) {
	    byte index = (byte) (this.resources[x][y].getFrameIndex() & 0xFF);
	    
	    Pos sheetPoint = map.getTheater().getShpTexturePoint(this.resources[x][y].getSpriteName());
	    
	    int sX = sheetPoint.getCellX();
	    int sY = sheetPoint.getCellY();

	    if (sX != -1 && sY != -1) {
		ImageView view = this.map.getTheater().getSpriteSheet().renderInUse(x * 24, y * 24, sX, sY + index * 24);
		this.views[x][y] = view;
		this.sheetX[x][y] = sX;
		this.sheetY[x][y] = sY;
		root.getChildren().add(view);
            }
	}
    }

    public boolean isCellEmpty(int x, int y) {
	return /*map.isInMap(x * 24, y * 24) ||*/ this.resources[x][y] == null;
    }
    
    /**
     * Takes one scoop of ore from the cell: the ore thins out on screen, and
     * the cell is cleared from the map and the screen once it is used up.
     * Returns the resource type taken, or -1 if the cell was empty.
     */
    public int harvestCell(int x, int y) {
	ResourceCell resource = this.resources[x][y];
	if (resource == null) {
	    return -1;
	}
	resource.density = (byte) Math.max(0, resource.density - DENSITY_PER_BALE);
	if (resource.density <= 0) {
	    this.clearCell(x, y);
	} else {
	    this.updateView(x, y);
	}
	return resource.type;
    }

    /** Removes the cell's ore from the map and its picture from the screen. */
    private void clearCell(int x, int y) {
	this.resources[x][y] = null;
	ImageView view = this.views[x][y];
	if (view != null) {
	    view.setVisible(false);
	    if (view.getParent() instanceof Pane) {
		((Pane) view.getParent()).getChildren().remove(view);
	    }
	    this.views[x][y] = null;
	}
    }

    /** Shows the sprite frame that matches the cell's remaining density. */
    private void updateView(int x, int y) {
	ImageView view = this.views[x][y];
	ResourceCell cell = this.resources[x][y];
	if (view == null || cell == null) {
	    return;
	}
	int index = Math.max(0, cell.getFrameIndex());
	view.setViewport(new Rectangle2D(this.sheetX[x][y], this.sheetY[x][y] + index * 24, 24, 24));
    }

    /** The picture of a cell's ore, or null if none is shown (for tests). */
    public ImageView getView(int x, int y) {
	return this.views[x][y];
    }

    public boolean isCellEmpty(Pos targetCell) {
	return isCellEmpty(targetCell.getCellX(), targetCell.getCellY());
    }

    public int harvestCell(Pos currentCell) {
	return harvestCell(currentCell.getCellX(), currentCell.getCellY());
    }

    public void destroy(Pos tile) {
	this.clearCell(tile.getCellX(), tile.getCellY());
    }
}
