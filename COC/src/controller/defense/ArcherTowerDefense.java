package controller.defense;

import javafx.application.Platform;

import javafx.scene.layout.AnchorPane;
import javafx.scene.paint.Color;
import javafx.geometry.Point2D;
import javafx.scene.image.ImageView;

import cr0s.javara.render.map.Map;
import cr0s.javara.entity.MobileEntity;
import cr0s.javara.entity.building.china.ArcherTower;
import controller.attack.AttackEffects;

import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import util.Log;

public class ArcherTowerDefense extends Thread {
    public ArcherTowerDefense(AnchorPane root, Map map, ArcherTower archerTower, AtomicInteger capacityInt) {
        this.root = root;
        this.map = map;
        this.archerTower = archerTower;
        this.capacityInt = capacityInt;
    }

    private final AnchorPane root;
    private final Map map;
    private final ArcherTower archerTower;
    private final AtomicInteger capacityInt;

    @Override
    public synchronized void run() {
        while (!archerTower.isDead()) {
            MobileEntity hero = selectHero();
            if (archerTower.isDead())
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
                if (width < archerTower.getRange()) {
                    hero = attackingHero;
                }
            }
        }
        if (hero != null) {
            Log.trace("defense", archerTower + " selected target " + hero);
        }
        if (map.getBuildingsMap().isEmpty() || archerTower.getHp() <= 0) {
            archerTower.setDead();
        }
        if (!archerTower.isDead() && hero == null){
            try {
                wait(1000);
            } catch (InterruptedException e) {
                Log.error("defense", "Interrupted in ArcherTowerDefense", e);
            }
        }
        return hero;
    }

    private synchronized void attack(MobileEntity hero){
        while (hero.getHp() >= 0) {
            if (archerTower.getHp() <= 0 || (map.getAttackingHeroes().isEmpty() && capacityInt.get() == 0)) {
                archerTower.setDead();
                break;
            }
            
            double heroCx = hero.getImageView().localToScene(hero.getImageView().getLayoutBounds()).getCenterX();
            double heroCy = hero.getImageView().localToScene(hero.getImageView().getLayoutBounds()).getCenterY();
            double towerX = muzzleX();
            double towerY = muzzleY();
            double dist = Math.sqrt(Math.pow(towerX - heroCx, 2) + Math.pow(towerY - heroCy, 2));
            if (dist >= archerTower.getRange()) {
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

            if (root.getChildren().contains(hero.getImageView())) {
                ImageView target = hero.getImageView();
                Platform.runLater(() -> AttackEffects.projectile(root, towerX, towerY,
                        () -> AttackEffects.center(target), Color.web("#B442F7"), 450,
                        () -> {
                            Point2D hit = AttackEffects.center(target);
                            AttackEffects.flashImpact(root, hit.getX(), hit.getY(), Color.web("#B442F7"));
                        }));
                hero.setHp(hero.getHp() - (archerTower.getDamagePerSecond()));
                Log.trace("defense", archerTower + " hit " + hero + " (hp=" + hero.getHp() + ")");
                try {
                    wait(1000);
                } catch (InterruptedException e) {
                    Log.error("defense", "Interrupted in ArcherTowerDefense", e);
                }
            }
        }
    }

    /** Where shots leave the tower: the top of its drawn image, not a fixed pixel offset. */
    private double muzzleX() {
        javafx.scene.image.ImageView v = archerTower.getImageView();
        return v.getX() + v.getLayoutBounds().getWidth() * 0.5;
    }

    private double muzzleY() {
        javafx.scene.image.ImageView v = archerTower.getImageView();
        return v.getY() + v.getLayoutBounds().getHeight() * 0.19;
    }

    public synchronized void myNotify(){
        notify();
    }
}
