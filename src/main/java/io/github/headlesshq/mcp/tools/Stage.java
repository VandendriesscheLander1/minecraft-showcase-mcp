package io.github.headlesshq.mcp.tools;

import java.awt.Rectangle;

/**
 * Where {@link ShowcaseTools} puts blocks and the camera: a grid with space between blocks, seen from
 * the south at an angle, as close as possible while everything is still in view.
 */
record Stage(int originX, int columns, int rows, int height, double yaw, double pitch, double eyeX, double eyeY, double eyeZ, double fov) {
    /** High above the terrain, but below the build limit of old versions. */
    static final int Y = 200;
    static final int MAX_BLOCKS = 40;
    private static final double PITCH = 35;
    /** Larger than the distance in a row, so that blocks do not hide the ones behind them. */
    private static final int ROW_DISTANCE = 3;
    // ponytail: assumes a 16:9 window when choosing the distance, narrower windows may cut off the sides
    private static final double ASPECT = 16 / 9.0;

    /**
     * @param originX the x coordinate of the first block.
     * @param angle   how far the camera is turned around the stage in degrees, 0 is from the south, 180 from the north.
     */
    static Stage of(int originX, int blocks, int height, double angle, double fov) {
        int columns = (int) Math.ceil(Math.sqrt(blocks * 2));
        columns = Math.min(columns, blocks);
        int rows = (blocks + columns - 1) / columns;
        columns = (blocks + rows - 1) / rows; // 2 rows of 2 instead of 3 and 1
        double yaw = 180 - angle;
        double tan = Math.tan(Math.toRadians(fov / 2));
        for (double distance = 2; ; distance += 0.25) {
            double[] forward = forward(yaw, PITCH);
            Stage stage = new Stage(originX, columns, rows, height, yaw, PITCH,
                                    originX + columns - 0.5 - forward[0] * distance,
                                    Y + height / 2.0 - forward[1] * distance,
                                    (ROW_DISTANCE * (rows - 1) + 1) / 2.0 - forward[2] * distance, fov);
            double[] bounds = stage.bounds();
            double limit = 0.92 * tan;
            if (bounds != null && bounds[0] > -limit * ASPECT && bounds[2] < limit * ASPECT && bounds[1] > -limit && bounds[3] < limit
                || distance > 100) {
                return stage;
            }
        }
    }

    int x(int index) {
        return originX + 2 * (index % columns);
    }

    int z(int index) {
        return ROW_DISTANCE * (index / columns);
    }

    /**
     * @return in which order the camera sees the blocks.
     */
    String order() {
        return switch (Math.floorMod(Math.round((180 - yaw) / 90), 4)) {
            case 0 -> "back row first, each from left to right";
            case 1 -> "right row first, each from back to front";
            case 2 -> "front row first, each from right to left";
            default -> "left row first, each from front to back";
        };
    }

    /**
     * @return the part of a screenshot that shows the stage, with a small margin.
     */
    Rectangle crop(int width, int height) {
        double[] bounds = bounds();
        Rectangle image = new Rectangle(width, height);
        if (bounds == null) {
            return image;
        }

        double scale = height / 2.0 / Math.tan(Math.toRadians(fov / 2));
        double margin = height * 0.03;
        int left = (int) (width / 2.0 + bounds[0] * scale - margin);
        int top = (int) (height / 2.0 - bounds[3] * scale - margin);
        int right = (int) (width / 2.0 + bounds[2] * scale + margin);
        int bottom = (int) (height / 2.0 - bounds[1] * scale + margin);
        return image.intersection(new Rectangle(left, top, right - left, bottom - top));
    }

    /**
     * @return min x, min y, max x and max y of the stage on a plane at distance 1, or {@code null} if a corner is behind the camera.
     */
    private double[] bounds() {
        double[] f = forward(yaw, pitch);
        double[] r = {-Math.cos(Math.toRadians(yaw)), 0, -Math.sin(Math.toRadians(yaw))};
        double[] u = {r[1] * f[2] - r[2] * f[1], r[2] * f[0] - r[0] * f[2], r[0] * f[1] - r[1] * f[0]};
        double[] bounds = {Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (int corner = 0; corner < 8; corner++) {
            double[] d = {
                originX + ((corner & 1) == 0 ? 0 : 2 * columns - 1) - eyeX,
                ((corner & 2) == 0 ? Y : Y + height) - eyeY,
                ((corner & 4) == 0 ? 0 : ROW_DISTANCE * (rows - 1) + 1) - eyeZ
            };
            double depth = dot(d, f);
            if (depth < 0.1) {
                return null;
            }

            double x = dot(d, r) / depth;
            double y = dot(d, u) / depth;
            bounds[0] = Math.min(bounds[0], x);
            bounds[1] = Math.min(bounds[1], y);
            bounds[2] = Math.max(bounds[2], x);
            bounds[3] = Math.max(bounds[3], y);
        }

        return bounds;
    }

    private static double[] forward(double yaw, double pitch) {
        double y = Math.toRadians(yaw);
        double p = Math.toRadians(pitch);
        return new double[]{-Math.sin(y) * Math.cos(p), -Math.sin(p), Math.cos(y) * Math.cos(p)};
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

}
