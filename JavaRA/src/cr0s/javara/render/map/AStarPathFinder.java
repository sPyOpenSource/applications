package cr0s.javara.render.map;

import cr0s.javara.entity.MobileEntity;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;
import java.util.Arrays;
import java.util.PriorityQueue;
import javafx.scene.shape.Path;
import javafx.scene.shape.MoveTo;

/**
 * A* pathfinding on the cell grid with a Manhattan heuristic and
 * 4-connectivity.
 *
 * Search state lives in flat arrays indexed by cell, reused between searches
 * (a generation stamp marks which entries belong to the current search), and
 * the open set is a heap of packed (fCost, cell) longs with stale entries
 * skipped when polled. The earlier version used a HashMap of node objects and
 * PriorityQueue.contains(), a linear scan per neighbour, so a search for an
 * unreachable goal, which floods the whole map, took quadratic time.
 *
 * @author opencode
 */
public class AStarPathFinder {

    // Eight directions: straight steps cost 10, diagonal ones 14 (about 10 x
    // sqrt 2). With only the four straight ones, a unit heading north-west
    // zig-zagged N, W, N, W and flipped its facing every cell.
    private static final int[] DX = { 0, 0, 1, -1, 1, 1, -1, -1 };
    private static final int[] DY = { 1, -1, 0, 0, 1, -1, 1, -1 };
    private static final int[] STEP_COST = { 10, 10, 10, 10, 14, 14, 14, 14 };

    private final World world;
    private final int maxSearchDistance;

    private int width, height;
    private int[] gCost;
    private int[] parent;
    private int[] stamp;
    private int generation;
    /** 1 where terrain (water, river, rock) blocks ground units; built once per map. */
    private byte[] terrainBlocked;
    private TileMap terrainFor;
    private final PriorityQueue<Long> open = new PriorityQueue<>();

    public AStarPathFinder(World world, int MAX_SEARCH_DISTANCE) {
        this.world = world;
        this.maxSearchDistance = MAX_SEARCH_DISTANCE;
    }

    private void ensureBuffers(int w, int h) {
        if (this.gCost == null || this.width != w || this.height != h) {
            this.width = w;
            this.height = h;
            this.gCost = new int[w * h];
            this.parent = new int[w * h];
            this.stamp = new int[w * h];
            this.generation = 0;
            this.terrainBlocked = null;
        }
        if (++this.generation == Integer.MAX_VALUE) {
            Arrays.fill(this.stamp, 0);
            this.generation = 1;
        }
    }

    private void ensureTerrain() {
        TileMap map = this.world.getMap();
        if (this.terrainBlocked != null && this.terrainFor == map) {
            return;
        }
        this.terrainFor = map;
        this.terrainBlocked = new byte[this.width * this.height];
        for (int x = 0; x < this.width; x++) {
            for (int y = 0; y < this.height; y++) {
                int surfaceId = map.getSurfaceIdAt(new Pos(x, y));
                if (surfaceId == TileSet.SURFACE_WATER_ID
                        || surfaceId == TileSet.SURFACE_RIVER_ID
                        || surfaceId == TileSet.SURFACE_ROCK_ID) {
                    this.terrainBlocked[x * this.height + y] = 1;
                }
            }
        }
    }

    public Path findPath(MobileEntity me, Pos startPos, Pos goalPos) {
        int startX = startPos.getCellX();
        int startY = startPos.getCellY();
        int goalX = goalPos.getCellX();
        int goalY = goalPos.getCellY();

        if (startX == goalX && startY == goalY) {
            return new Path();
        }

        int[][] blockingMap = this.world.blockingEntityMap.blockingMap;
        int mapW = blockingMap.length;
        int mapH = (mapW > 0) ? blockingMap[0].length : 0;
        if (startX < 0 || startX >= mapW || startY < 0 || startY >= mapH) {
            return null;
        }

        ensureBuffers(mapW, mapH);
        ensureTerrain();

        final int gen = this.generation;
        final long maxVisited = Math.min((long) this.maxSearchDistance * this.maxSearchDistance, (long) mapW * mapH);
        int visited = 0;

        int start = startX * mapH + startY;
        int goal = (goalX >= 0 && goalX < mapW && goalY >= 0 && goalY < mapH) ? goalX * mapH + goalY : -1;

        this.open.clear();
        this.stamp[start] = gen;
        this.gCost[start] = 0;
        this.parent[start] = -1;
        this.open.add(pack(octile(startX, startY, goalX, goalY), start));
        visited++;

        while (!this.open.isEmpty()) {
            long top = this.open.poll();
            int cur = (int) top;
            int cx = cur / mapH;
            int cy = cur % mapH;
            int g = this.gCost[cur];
            if ((int) (top >>> 32) != g + octile(cx, cy, goalX, goalY)) {
                continue; // stale entry: this cell was reached more cheaply later
            }

            if (cur == goal) {
                // A blocked goal (a building being attacked) is never entered:
                // the path ends next to it.
                boolean goalBlocked = blockingMap[cx][cy] == -1 || this.terrainBlocked[cur] != 0;
                int end = (goalBlocked && this.parent[cur] != -1) ? this.parent[cur] : cur;
                return reconstructPath(end, mapH);
            }

            for (int d = 0; d < DX.length; d++) {
                int nx = cx + DX[d];
                int ny = cy + DY[d];
                if (nx < 0 || nx >= mapW || ny < 0 || ny >= mapH) {
                    continue;
                }
                int n = nx * mapH + ny;
                // The goal may be a building's own cell (attacking it); let
                // the search finish there, or it floods the whole map every
                // time and never finds a path. Move stops short of the
                // blocked cell on its own.
                if (n != goal) {
                    // -1 marks a cell occupied by a building.
                    if (blockingMap[nx][ny] == -1) {
                        continue;
                    }
                    if (this.terrainBlocked[n] != 0) {
                        continue;
                    }
                }
                // No cutting corners: a diagonal step needs both cells beside it free.
                if (DX[d] != 0 && DY[d] != 0
                        && (blockedCell(blockingMap, cx + DX[d], cy, mapH) || blockedCell(blockingMap, cx, cy + DY[d], mapH))) {
                    continue;
                }

                int ng = g + STEP_COST[d];
                if (this.stamp[n] != gen) {
                    this.stamp[n] = gen;
                    visited++;
                } else if (ng >= this.gCost[n]) {
                    continue;
                }
                this.gCost[n] = ng;
                this.parent[n] = cur;
                this.open.add(pack(ng + octile(nx, ny, goalX, goalY), n));
            }

            if (visited > maxVisited) {
                break;
            }
        }

        return null; // no route found
    }

    /** Cheapest cost with straight (10) and diagonal (14) steps and nothing in the way. */
    private static int octile(int x, int y, int gx, int gy) {
        int dx = Math.abs(x - gx);
        int dy = Math.abs(y - gy);
        return 10 * Math.max(dx, dy) + 4 * Math.min(dx, dy);
    }

    private boolean blockedCell(int[][] blockingMap, int x, int y, int mapH) {
        return blockingMap[x][y] == -1 || this.terrainBlocked[x * mapH + y] != 0;
    }

    private static long pack(int f, int cell) {
        return ((long) f << 32) | (cell & 0xffffffffL);
    }

    private Path reconstructPath(int end, int mapH) {
        int length = 0;
        for (int c = end; c != -1; c = this.parent[c]) {
            length++;
        }
        MoveTo[] points = new MoveTo[length];
        int i = length - 1;
        for (int c = end; c != -1; c = this.parent[c]) {
            // new Pos(int, int) takes cells, so the points are pixel positions.
            Pos p = new Pos(c / mapH, c % mapH);
            points[i--] = new MoveTo(p.getX(), p.getY());
        }
        Path path = new Path();
        path.getElements().addAll(points);
        return path;
    }
}
