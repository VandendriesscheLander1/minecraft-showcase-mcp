package io.github.headlesshq.mcp.tools;

import io.github.headlesshq.mcp.bridge.BridgeClient;
import io.github.headlesshq.mcp.instance.Instance;
import io.github.headlesshq.mcp.instance.InstanceManager;
import jakarta.inject.Inject;
import org.jspecify.annotations.Nullable;
import org.mcpjava.server.content.ImageContent;
import org.mcpjava.server.content.TextContent;
import org.mcpjava.server.tools.Tool;
import org.mcpjava.server.tools.ToolArg;
import org.mcpjava.server.tools.ToolResponse;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

/**
 * Shows blocks in the game with a single tool call: builds a stage, places the camera, takes a cropped screenshot
 * and reports as text what went wrong.
 */
public class ShowcaseTools {
    private static final String TAG = "showcase";
    /** Not translated, unlike the output of /execute. */
    private static final String PASSED = "hmc-passed";
    private static final String LEFTOVERS = "hmc-leftovers";
    /** The player can be in another dimension. */
    private static final String OVERWORLD = "/execute in minecraft:overworld ";
    private static final String FLOOR = "minecraft:light_gray_concrete";
    private static final Pattern ANSI = Pattern.compile("\u001B\\[[\\d;]*m");
    /** How long the client gets to receive and render the changed blocks. */
    private static final long RENDER_MILLIS = 700;
    private static final long TICK_MILLIS = 50;
    /** How long a step may take on top of its ticks: until the server and then the client start, and to render the last tick. */
    private static final long STEP_MILLIS = 150;
    /** New particles and display entities only become visible after a few ticks. */
    private static final int COMMAND_TICKS = 3;
    private static final int MAX_TICKS = 200;
    private static final int MAX_WIDTH = 800;

    /**
     * Particles and dying mobs of the last showcase can still be there, and a frozen game keeps them. So every showcase gets
     * another place, and clears the last one. By the time a place is used again they are gone.
     */
    private static final int PLACES = 8;
    private static final int PLACE_DISTANCE = 64;

    private final AtomicInteger showcases = new AtomicInteger();

    @Inject
    InstanceManager instanceManager;

    @Tool(name = "showcase", description = """
        Shows blocks in a running client: builds a stage at y 200, places the blocks in rows, and returns
        one cropped screenshot plus every block that failed to place or changed. Pass all states and directions you
        want to see in one call. The camera looks north, so blocks with facing=south show their front.
        Time is frozen and only moves by ticks and intervalTicks, so results are repeatable. For animations use several frames.
        To show only entities, items or particles pass the block minecraft:air and summon them with commands, e.g. a
        minecraft:mannequin or minecraft:armor_stand with equipment, or a minecraft:item_display.
        Only works in a singleplayer world with cheats that is marked as a test world, needs a client that is not headless.""")
    public ToolResponse showcase(
        @ToolArg(description = "The instance id.") String instance,
        @ToolArg(description = "Blocks as in /setblock, e.g. minecraft:furnace[facing=south,lit=true].") List<String> blocks,
        @ToolArg(description = "Commands to run after placing. {0} is replaced with the position of the first block, "
            + "{1} the second, ... For other positions: execute positioned {0} run setblock ~ ~1 ~ stone. "
            + "After positioned {0}, ~ ~ ~ is the middle of the bottom of the block.",
            required = false) List<String> commands,
        @ToolArg(description = "Turns the camera around the stage in degrees, 180 shows the back.", defaultValue = "20") int angle,
        @ToolArg(description = "Height of the tallest thing on the stage in blocks.", defaultValue = "1") int height,
        @ToolArg(description = "Game ticks (20 per second) to run after the commands, before the first screenshot. "
            + "Default 0, or 3 with commands or item: particles and display entities are invisible until the game ticks.",
            required = false) Integer ticks,
        @ToolArg(description = "Number of screenshots, joined into one image.", defaultValue = "1") int frames,
        @ToolArg(description = "Game ticks to run between frames.", defaultValue = "10") int intervalTicks,
        @ToolArg(description = "Shows the stage in first person with this item in the hand, e.g. minecraft:bow. Not cropped.",
            required = false) String item,
        @ToolArg(description = "Hold right click with the item.", defaultValue = "false") boolean use
    ) throws InterruptedException {
        if (blocks == null || blocks.isEmpty() || blocks.size() > Stage.MAX_BLOCKS) {
            return ToolResponse.ofError("Pass 1 to " + Stage.MAX_BLOCKS + " blocks.");
        }

        boolean firstPerson = item != null && !item.isBlank();
        int firstTicks = ticks != null ? ticks : firstPerson || commands != null && !commands.isEmpty() ? COMMAND_TICKS : 0;
        if (height < 1 || height > 8 || frames < 1 || frames > 12
            || firstTicks < 0 || firstTicks > MAX_TICKS || intervalTicks < 1 || intervalTicks > MAX_TICKS) {
            return ToolResponse.ofError("height must be 1-8, frames 1-12, ticks 0-" + MAX_TICKS + " and intervalTicks 1-" + MAX_TICKS + ".");
        }

        if (use && !firstPerson) {
            return ToolResponse.ofError("use needs an item.");
        }

        Optional<Instance> found = instanceManager.get(instance);
        if (found.isEmpty()) {
            return ToolResponse.ofError("No instance with id " + instance);
        }

        Instance client = found.get();
        Optional<BridgeClient> bridge = client.isControllable() ? client.bridge(Duration.ofSeconds(5)) : Optional.empty();
        if (bridge.isEmpty()) {
            return ToolResponse.ofError("Instance " + instance + " can not be controlled (yet).");
        }

        try {
            return new Session(client, bridge.get(), showcases).show(blocks, commands == null ? List.of() : commands, angle, height,
                                                                     firstTicks, frames, intervalTicks, firstPerson ? item : null, use);
        } catch (IOException e) {
            return ToolResponse.ofError(e.getMessage());
        }
    }

    private record Session(Instance client, BridgeClient bridge, AtomicInteger showcases) {
        ToolResponse show(List<String> blocks, List<String> commands, int angle, int height, int ticks, int frames, int interval,
                          @Nullable String item, boolean use) throws IOException, InterruptedException {
            // the stage overwrites blocks, never do that in a world somebody plays in
            if (!passes(run(List.of(List.of(check("entity @s[tag=" + TAG + "]")))).getFirst())) {
                return ToolResponse.ofError("This world is not marked as a test world. The showcase overwrites blocks and changes the "
                    + "game mode. If this world was made for testing, or the user agrees, mark it with chat: /tag @s add " + TAG);
            }

            Stage stage;
            int tries = 0;
            do { // something was left there, e.g. by a previous MCP server: it is cleared now, but its particles are not gone yet
                int place = showcases.getAndIncrement();
                if (place > 0) {
                    run(List.of(clear(originX(place - 1))));
                }

                stage = Stage.of(originX(place), blocks.size(), height, angle, fov(client.getGameDir()));
            } while (prepare(stage) && ++tries <= PLACES);
            return show(stage, blocks, commands, ticks, frames, interval, item, use);
        }

        private ToolResponse show(Stage stage, List<String> blocks, List<String> commands, int ticks, int frames, int interval,
                                  @Nullable String item, boolean use) throws IOException, InterruptedException {
            List<String> notes = new ArrayList<>(missingModels(client.getHistory().stream().map(Instance.Line::text).toList(), blocks));
            try {
                run(List.of(List.of("/tick freeze"))); // waits for the answer, which would otherwise be in the output of the first block
                List<List<String>> checks = IntStream.range(0, blocks.size())
                    .mapToObj(i -> List.of(checkBlock(stage, i, blocks.get(i)))).toList();
                List<List<String>> placing = new ArrayList<>();
                for (int i = 0; i < blocks.size(); i++) {
                    placing.add(List.of("/setblock " + position(stage, i) + " " + blocks.get(i)));
                    placing.add(checks.get(i));
                }

                List<List<String>> placed = run(placing);
                for (int i = 0; i < blocks.size(); i++) {
                    if (!passes(placed.get(2 * i + 1))) {
                        notes.add(blocks.get(i) + ": " + String.join(" ", placed.get(2 * i)));
                    }
                }

                List<String> lines = commands.stream().map(command -> insertPositions(stage, blocks.size(), command)).toList();
                List<List<String>> outputs = run(lines.stream().map(List::of).toList());
                for (int i = 0; i < lines.size(); i++) {
                    notes.add(lines.get(i) + ": " + String.join(" ", outputs.get(i)));
                }

                if (item != null && !passes(run(List.of(hold(item))).getFirst())) {
                    return ToolResponse.ofError("Could not hold " + item + ", check instance_log.");
                }

                BufferedImage image = capture(stage, ticks, frames, interval, item != null, use);
                List<List<String>> after = run(checks);
                for (int i = 0; i < blocks.size(); i++) {
                    if (passes(placed.get(2 * i + 1)) && !passes(after.get(i))) {
                        notes.add(blocks.get(i) + ": changed after it was placed");
                    }
                }

                return respond(stage, blocks.size(), notes, image);
            } finally {
                if (item != null) {
                    send("/item replace entity @s weapon.mainhand with minecraft:air");
                    send("/gamemode spectator");
                }

                send("/tick unfreeze");
            }
        }

        /**
         * @return whether something was on the stage before, which can have left particles.
         */
        private boolean prepare(Stage stage) throws IOException, InterruptedException {
            send("/gamemode spectator");
            send(String.format(Locale.ROOT, "/execute in minecraft:overworld run tp @s %.3f %.3f %.3f %.2f %.2f",
                               stage.eyeX(), stage.eyeY() - 1.62, stage.eyeZ(), stage.yaw(), stage.pitch()));
            send("/time set 6000");
            send("/weather clear");
            int floor = Stage.Y - 1;
            int west = stage.originX() - 4;
            int east = stage.originX() + 24;
            boolean leftovers = false;
            for (int attempt = 0; attempt < 20; attempt++) { // the chunks might have to load first
                // the floor stays until the blocks on it are gone, otherwise they would break and leave particles
                List<String> commands = new ArrayList<>(clear(stage.originX()));
                commands.add("/fill " + west + " " + floor + " -4 " + east + " " + floor + " 24 " + FLOOR);
                commands.add(check("block " + west + " " + floor + " -4 " + FLOOR + " if block " + east + " " + floor + " 24 " + FLOOR));
                List<String> output = run(List.of(commands)).getFirst();
                leftovers |= output.contains(LEFTOVERS);
                if (passes(output)) {
                    return leftovers;
                }

                Thread.sleep(250);
            }

            throw new IOException("Could not build the stage, check instance_log.");
        }

        /**
         * The game is frozen, so waiting for the client to render does not skip any of the animation.
         */
        private BufferedImage capture(Stage stage, int ticks, int frames, int interval, boolean firstPerson, boolean use)
            throws IOException, InterruptedException {
            Path file = client.getGameDir().resolve("screenshots").resolve("showcase.png");
            Files.createDirectories(file.getParent());
            List<BufferedImage> images = new ArrayList<>();
            if (!firstPerson) {
                send("key f1"); // hides chat and HUD, but also the hand
            }

            try {
                Thread.sleep(RENDER_MILLIS);
                if (use) {
                    send("key mouse.right -indefinite");
                }

                for (int i = 0; i < frames; i++) {
                    step(i == 0 ? ticks : interval);
                    if (firstPerson) { // clears the chat
                        send("key f3 -indefinite");
                        send("key d");
                        send("key f3 -release");
                    }

                    Files.deleteIfExists(file);
                    String output = send("screenshot " + Args.quote(file.toString()));
                    BufferedImage image = Files.isRegularFile(file) ? ImageIO.read(file.toFile()) : null;
                    if (image == null) {
                        throw new IOException("Could not take a screenshot, is the client headless? " + output);
                    }

                    Rectangle crop = firstPerson ? new Rectangle(image.getWidth(), image.getHeight())
                        : stage.crop(image.getWidth(), image.getHeight());
                    images.add(image.getSubimage(crop.x, crop.y, crop.width, crop.height));
                }
            } finally {
                if (use) {
                    send("key mouse.right -release");
                }

                if (!firstPerson) {
                    send("key f1");
                }
            }

            BufferedImage joined = join(images);
            ImageIO.write(joined, "png", file.toFile()); // for the user
            return joined;
        }

        private void step(int ticks) throws IOException, InterruptedException {
            if (ticks > 0) {
                send("/tick step " + ticks);
                Thread.sleep(ticks * TICK_MILLIS + STEP_MILLIS);
            }
        }

        private ToolResponse respond(Stage stage, int blocks, List<String> notes, BufferedImage image) throws IOException {
            StringBuilder text = new StringBuilder();
            text.append(stage.columns()).append(" per row, ").append(stage.order()).append(". First at ").append(position(stage, 0));
            if (blocks > 1) {
                text.append(", last at ").append(position(stage, blocks - 1));
            }

            text.append('.');
            notes.forEach(note -> text.append('\n').append(note));
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            ImageIO.write(image, "png", png);
            return ToolResponse.builder()
                .addContent(TextContent.of(text.toString()))
                .addContent(ImageContent.of(png.toByteArray(), "image/png"))
                .build();
        }

        /**
         * Runs groups of commands and waits until the server answered all of them. Everything is sent at once,
         * because waiting for the log is slow.
         *
         * @return the chat lines each group caused.
         */
        private List<List<String>> run(List<List<String>> groups) throws IOException, InterruptedException {
            String marker = "hmc-end-" + System.nanoTime();
            long before = client.getLastLineNumber();
            for (int i = 0; i < groups.size(); i++) {
                for (String command : groups.get(i)) {
                    send(command);
                }

                send("/tellraw @s \"" + marker + "-" + i + ".\"");
            }

            List<List<String>> result = new ArrayList<>();
            for (int i = 0; i < groups.size(); i++) {
                Optional<Instance.Line> end = client.waitForLine(
                    Pattern.compile("\\[CHAT].*" + marker + "-" + i + "\\."), before, Duration.ofSeconds(10));
                if (end.isEmpty()) {
                    throw new IOException("The game did not answer. Is the client in a world, and are cheats allowed?");
                }

                long from = before;
                result.add(client.getHistory().stream()
                    .filter(line -> line.n() > from && line.n() < end.get().n() && line.text().contains("[CHAT]"))
                    .map(line -> ANSI.matcher(line.text().substring(line.text().indexOf("[CHAT]") + 6)).replaceAll("").strip())
                    .toList());
                before = end.get().n();
            }

            return result;
        }

        private String send(String command) throws IOException, InterruptedException {
            BridgeClient.Result result = bridge.command(command, 20);
            if (result.error() != null || result.timedOut()) {
                throw new IOException(command + " failed: " + (result.timedOut() ? "timed out" : result.error()));
            }

            return result.output().strip();
        }
    }

    private static int originX(int place) {
        return PLACE_DISTANCE * (place % PLACES);
    }

    /**
     * Removes the blocks and entities on a stage, and says {@link #LEFTOVERS} if there were any.
     */
    private static List<String> clear(int originX) {
        int west = originX - 4;
        String box = ",z=-4,dx=28,dy=12,dz=28]";
        String entities = "@e[type=!player,x=" + west + ",y=" + (Stage.Y - 1) + box;
        return List.of(
            OVERWORLD + "store success storage hmc:showcase leftovers byte 1 run fill "
                + west + " " + Stage.Y + " -4 " + (west + 28) + " " + (Stage.Y + 8) + " 24 minecraft:air",
            say("data storage hmc:showcase {leftovers:1b}", LEFTOVERS),
            say("entity " + entities, LEFTOVERS),
            // killed out of sight in the void, on the stage they would leave dying mobs, smoke and drops
            OVERWORLD + "as " + entities + " at @s run tp @s ~ ~-1000 ~",
            OVERWORLD + "run kill @e[type=!player,x=" + west + ",y=" + (Stage.Y - 1001) + box);
    }

    private static List<String> hold(String item) {
        return List.of(
            "/gamemode creative", // keeps flying where the spectator was
            "/item replace entity @s weapon.mainhand with minecraft:air", // so that the check only passes with the new item
            "/item replace entity @s weapon.mainhand with " + item,
            check("items entity @s weapon.mainhand *"));
    }

    private static String check(String condition) {
        return say(condition, PASSED);
    }

    private static String say(String condition, String text) {
        return OVERWORLD + "if " + condition + " run tellraw @s \"" + text + "\"";
    }

    private static String checkBlock(Stage stage, int index, String block) {
        return check("block " + position(stage, index) + " " + block);
    }

    private static boolean passes(List<String> output) {
        return output.contains(PASSED);
    }

    /**
     * The game shows a purple and black cube for blocks without a model, and only the log says why.
     *
     * @return the first message of each block since the resources were loaded.
     */
    static List<String> missingModels(List<String> log, List<String> blocks) {
        int reload = 0;
        for (int i = 0; i < log.size(); i++) {
            if (log.get(i).contains("Reloading ResourceManager")) {
                reload = i;
            }
        }

        List<String> loaded = log.subList(reload, log.size());
        return blocks.stream()
            .map(block -> block.replaceFirst("[\\[{].*", ""))
            .map(id -> id.contains(":") ? id : "minecraft:" + id)
            .distinct()
            .flatMap(id -> loaded.stream()
                .filter(line -> line.contains("Missing model for variant") && line.contains("Block{" + id + "}"))
                .limit(1)
                .map(line -> id + ": " + line.substring(line.indexOf("Missing model"))))
            .toList();
    }

    static String insertPositions(Stage stage, int blocks, String command) {
        String result = command.startsWith("/") ? command : "/" + command;
        for (int i = 0; i < blocks; i++) {
            result = result.replace("{" + i + "}", position(stage, i));
        }

        return result;
    }

    private static String position(Stage stage, int index) {
        return stage.x(index) + " " + Stage.Y + " " + stage.z(index);
    }

    /**
     * Joins frames from left to right and top to bottom, and shrinks the result to {@link #MAX_WIDTH}: images cost tokens by size.
     */
    static BufferedImage join(List<BufferedImage> images) {
        int columns = (int) Math.ceil(Math.sqrt(images.size()));
        int rows = (images.size() + columns - 1) / columns;
        int width = images.getFirst().getWidth();
        int height = images.getFirst().getHeight();
        double scale = Math.min(1, (double) MAX_WIDTH / (width * columns));
        int w = Math.max(1, (int) (width * scale));
        int h = Math.max(1, (int) (height * scale));
        BufferedImage result = new BufferedImage(w * columns, h * rows, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = result.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        for (int i = 0; i < images.size(); i++) {
            graphics.drawImage(images.get(i), i % columns * w, i / columns * h, w, h, null);
        }

        graphics.dispose();
        return result;
    }

    /**
     * @return the field of view in degrees from options.txt, where it is stored as -1 (30) to 1 (110).
     */
    static double fov(Path gameDir) {
        try (var lines = Files.lines(gameDir.resolve("options.txt"))) {
            return lines.filter(line -> line.startsWith("fov:")).findFirst()
                .map(line -> 70 + 40 * Double.parseDouble(line.substring(4))).orElse(70.0);
        } catch (IOException | RuntimeException e) {
            return 70;
        }
    }

}
