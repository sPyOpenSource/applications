package cr0s.javara.entity.building.china;

import cr0s.javara.entity.building.EntityBuilding;
import cr0s.javara.util.Pos;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;

public class TownHall extends EntityBuilding {
    public TownHall(Pos x) {
        //super(BuildingType.REFERENCES, 6800, "assets/png/town.png", 120, 120, x, y);
        super(x, 120, 120, "-xxx- xxxxx xxxxx xxxxx -xxx-");
        // Was 6800 HP with no max set; now in line with the construction yard.
        setMaxHp(1500);
        setHp(getMaxHp());
        Image view = new Image("assets/png/town.png", true);
        setImageView(new ImageView(view));
        getImageView().setX(x.getX());
        getImageView().setY(x.getY());
        getImages().add(view);
        name = "townHall";
    }

    @Override
    public StackPane renderEntity() {
        StackPane combined = new StackPane();
        combined.getChildren().add(getImageView());
        return combined;
    }

    @Override
    public boolean shouldRenderedInPass(int passNum) {
        return true;
    }

    // The town hall is 120x120 px with a 5x5 footprint. These used to return
    // 2, so only its top-left 2x2 cells were checked and blocked, and other
    // buildings could be placed on the rest of it.
    @Override
    public int getHeightInTiles() {
        return this.tileHeight;
    }

    @Override
    public int getWidthInTiles() {
        return this.tileWidth;
    }
}
