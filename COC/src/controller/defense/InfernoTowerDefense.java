package controller.defense;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.geometry.Point2D;
import javafx.scene.image.ImageView;
import javafx.scene.layout.AnchorPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.LineTo;
import javafx.scene.shape.MoveTo;
import javafx.scene.shape.Path;

import cr0s.javara.entity.MobileEntity;
import cr0s.javara.entity.building.china.InfernoTower;
import cr0s.javara.render.map.Map;
import controller.attack.AttackEffects;

import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import util.Log;

public class InfernoTowerDefense extends Thread {
    public InfernoTowerDefense(AnchorPane root, Map map, InfernoTower infernoTower, AtomicInteger capacityInt) {
        this.root = root;
        this.map = map;
        this.infernoTower = infernoTower;
        this.capacityInt = capacityInt;
    }

    private final AnchorPane root;
    private final Map map;
    private final InfernoTower infernoTower;
    private final AtomicInteger capacityInt;
    private Path beamNode;

    @Override
    public synchronized void run() {
        while (!infernoTower.isDead()) {
            MobileEntity hero = selectHero();
            if (infernoTower.isDead())
                break;
            if (hero != null)
                attack(hero);
        }
    }
    private synchronized MobileEntity selectHero(){
        double width;
        MobileEntity hero = null;
        for (MobileEntity attackingHero : new ArrayList<>(map.getAttackingHeroes())) {
            if (root.getChildren().contains(attackingHero.getImageView())){
                width = Math.sqrt((Math.pow(muzzleX() - attackingHero.getImageView().localToScene(attackingHero.getImageView().getLayoutBounds()).getCenterX(), 2))
                        + Math.pow(muzzleY() - attackingHero.getImageView().localToScene(attackingHero.getImageView().getLayoutBounds()).getCenterY(), 2));
                if (width < infernoTower.getRange()) {
                    hero = attackingHero;
                }
            }
        }
        if (hero != null) {
            Log.trace("defense", infernoTower + " selected target " + hero);
        }
        if (map.getBuildingsMap().isEmpty() || infernoTower.getHp() <= 0) {
            infernoTower.setDead();
        }
        if (!infernoTower.isDead() && hero == null){
            try {
                wait(1000);
            } catch (InterruptedException e) {
                Log.error("defense", "Interrupted in InfernoTowerDefense", e);
            }
        }
        return hero;
    }
    private synchronized void attack(MobileEntity hero){
        if (!root.getChildren().contains(hero.getImageView())) {
            return;
        }
        while (hero.getHp() >= 0) {
            if (infernoTower.getHp() <= 0 || (map.getAttackingHeroes().isEmpty() && capacityInt.get() == 0)) {
                infernoTower.setDead();
                break;
            }
            double heroCx = hero.getImageView().localToScene(hero.getImageView().getLayoutBounds()).getCenterX();
            double heroCy = hero.getImageView().localToScene(hero.getImageView().getLayoutBounds()).getCenterY();
            double towerX = muzzleX();
            double towerY = muzzleY();
            double dist = Math.sqrt(Math.pow(towerX - heroCx, 2) + Math.pow(towerY - heroCy, 2));
            if (dist >= infernoTower.getRange()) {
                break;
            }
            if (!root.getChildren().contains(hero.getImageView())) {
                try {
                    wait(1000);
                } catch (InterruptedException e) {
                    e.printStackTrace();
                }
                continue;
            }

            if (beamNode == null) {
                Path beam = new Path(new MoveTo(towerX, towerY), new LineTo(heroCx, heroCy));
                beam.setStroke(Color.web("#FF6F00"));
                beamNode = beam;
                ImageView target = hero.getImageView();
                Platform.runLater(() -> {
                    LineTo end = (LineTo) beam.getElements().get(1);
                    // keep the beam's end on the unit as it walks
                    end.xProperty().bind(Bindings.createDoubleBinding(
                            () -> target.getBoundsInParent().getCenterX(), target.boundsInParentProperty()));
                    end.yProperty().bind(Bindings.createDoubleBinding(
                            () -> target.getBoundsInParent().getCenterY(), target.boundsInParentProperty()));
                    AttackEffects.energize(beam, Color.web("#FF6F00"));
                    root.getChildren().add(beam);
                });
            }
            hero.setHp(hero.getHp() - (infernoTower.getDamagePerSecond()));
            Log.trace("defense", infernoTower + " hit " + hero + " (hp=" + hero.getHp() + ")");
            ImageView struck = hero.getImageView();
            Platform.runLater(() -> {
                Point2D hit = AttackEffects.center(struck);
                AttackEffects.flashImpact(root, hit.getX(), hit.getY(), Color.web("#FF6F00"));
            });
            try {
                wait(1000);
            } catch (InterruptedException e) {
                Log.error("defense", "Interrupted in InfernoTowerDefense", e);
            }
        }
        Path finalBeamNode = beamNode;
        beamNode = null;
        Platform.runLater(() -> {
            if (finalBeamNode != null) {
                root.getChildren().remove(finalBeamNode);
            }
            myNotify();
        });
        try {
            wait();
        } catch (InterruptedException e) {
            e.printStackTrace();
        }
    }

    /** Where shots leave the tower: the top of its drawn image, not a fixed pixel offset. */
    private double muzzleX() {
        javafx.scene.image.ImageView v = infernoTower.getImageView();
        return v.getX() + v.getLayoutBounds().getWidth() * 0.54;
    }

    private double muzzleY() {
        javafx.scene.image.ImageView v = infernoTower.getImageView();
        return v.getY() + v.getLayoutBounds().getHeight() * 0.29;
    }

    public synchronized void myNotify(){
        notify();
    }
}
