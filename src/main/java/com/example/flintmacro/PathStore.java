package com.example.flintmacro;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Path waypoints, saved as JSON in config/flintmacro_path.json. */
public final class PathStore {
    /** type: "walk" = walk here. "warp" = reserved for later (command is run when reached). */
    public static final class Waypoint {
        public double x, y, z;
        public String type = "walk";
        public String command = "";
        public Waypoint() {}
        public Waypoint(double x, double y, double z) { this.x = x; this.y = y; this.z = z; }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("flintmacro_path.json");

    public final List<Waypoint> points = new ArrayList<>();

    public void load() {
        try {
            if (Files.exists(FILE)) {
                List<Waypoint> l = GSON.fromJson(Files.readString(FILE), new TypeToken<List<Waypoint>>() {}.getType());
                points.clear();
                if (l != null) points.addAll(l);
            }
        } catch (IOException | RuntimeException e) {
            e.printStackTrace();
        }
    }

    public void save() {
        try { Files.writeString(FILE, GSON.toJson(points)); } catch (IOException e) { e.printStackTrace(); }
    }
}
