package dev.orthlib.minecraft.challenge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.MalformedJsonException;
import dev.orthlib.api.challenge.ChallengeKey;
import dev.orthlib.api.challenge.Cover;
import dev.orthlib.api.document.DocumentLoader;
import dev.orthlib.api.persistence.AtomicFiles;
import dev.orthlib.api.validation.BoundedReader;
import dev.orthlib.api.validation.DecodeBudget;
import dev.orthlib.api.validation.DecodeException;
import dev.orthlib.api.validation.DecodeLimits;
import dev.orthlib.api.validation.DecodePath;
import dev.orthlib.api.validation.DecodeProblem;
import dev.orthlib.api.validation.DecodeResult;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntPredicate;
import java.util.function.ObjIntConsumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.Potion;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandlerItem;
import net.minecraftforge.oredict.OreDictionary;
import org.apache.logging.log4j.Logger;
import org.jspecify.annotations.Nullable;

/**
 * The pack maker's list of what answers a challenge, {@code config/orthlib/challenge-answers.json}: items, named by id
 * or ore dictionary name, that spend durability, themselves, energy or fluid, and potion effects, which spend nothing.
 * It is read when a server starts. A file that cannot be read changes nothing: the entries read last stay in use. An
 * entry with an unknown item, effect or fluid, or an ore name without items, is logged and skipped.
 */
final class AnswerFile {

    static final int VERSION = 1;
    /** The metadata of an entry that takes any. */
    static final int ANY = -1;

    private static final int MAX_META = Short.MAX_VALUE;
    /** For durability, items and millibuckets. */
    private static final int MAX_PRICE = 1_000_000;
    /** Energy comes in larger numbers. A step pays at most 20 periods, which still fits an int. */
    private static final int MAX_ENERGY = 100_000_000;
    /** A day of real time. */
    private static final int MAX_PERIOD = 24 * 60 * 60 * 20;
    private static final int MAX_BYTES = 1_048_576;
    private static final DecodeLimits LIMITS = new DecodeLimits(16, 65536, MAX_BYTES, 1024, 32);

    private static final String EMPTY = """
        {
          "version": 1,
          "notes": [
            "Each entry lets an item or a potion effect block a share of a challenge.",
            "Shares multiply: two halves (0.5 and 0.5) block 75%, not 100%. The second blocks half of what is left.",
            "Two entries for one item, such as one for air and one for heat, each pay their own spend.",
            "orthlib:air is oxygen. A filter mask adds none, so do not list one for it.",
            "The file is read when a world or a server starts. This is one entry:",
            "{ \\"item\\": \\"examplemod:air_mask\\", \\"meta\\": \\"any\\", \\"where\\": [\\"head\\"],",
            "  \\"challenge\\": \\"orthlib:air\\", \\"share\\": 0.5, \\"spend\\": { \\"durability\\": 1, \\"everyTicks\\": 1 } }",
            "An entry names exactly one of: item (with meta: \\"any\\" or a variant's number), ore (an ore dictionary",
            "name, without meta) or effect (a potion id, without where and spend).",
            "where: head, chest, legs, feet, hands, inventory.",
            "spend: everyTicks and one of durability, items (how many of the item), energy (Forge Energy), or fluid",
            "(a fluid's name) with amount (millibuckets). Twenty ticks are a second."
          ],
          "answers": []
        }
        """;

    /** What an entry names: an item and variant, an ore dictionary name or a potion. */
    sealed interface Target {
    }

    record OfItem(String item, int meta) implements Target {
    }

    record OfOre(String ore) implements Target {
    }

    record OfEffect(String effect) implements Target {
    }

    enum Kind {
        DURABILITY, ITEMS, ENERGY, FLUID
    }

    /**
     * The price of one period.
     *
     * @param fluid the fluid's name, empty for the other kinds
     */
    record Spend(Kind kind, int amount, int everyTicks, String fluid) {
    }

    /**
     * One entry as written, before its names are looked up. The id names it in the saved loads. An effect has no places
     * and no spend.
     */
    record Line(String id, Target target, Set<BodyPlace> where, ChallengeKey challenge, Cover cover,
            @Nullable Spend spend) {
    }

    /**
     * One entry in use.
     *
     * @param item of an entry that names an item
     * @param effect of an entry that names an effect
     * @param fluid of an entry that spends fluid
     */
    record Entry(Line line, @Nullable Item item, @Nullable Potion effect, @Nullable Fluid fluid) {

        boolean matches(ItemStack stack) {
            return switch (line.target()) {
                case OfItem named -> stack.getItem() == item
                    && (named.meta() == ANY || named.meta() == stack.getMetadata());
                // A damageable item's meta is its damage, which paying in durability changes.
                case OfOre named -> OreDictionary.getOres(named.ore(), false).stream()
                    .anyMatch(listed -> stack.getMaxDamage() > 0 ? listed.getItem() == stack.getItem()
                        : OreDictionary.itemMatches(listed, stack, false));
                case OfEffect named -> false;
            };
        }

        /** The items whose stacks may match: none for an effect. */
        Set<Item> items() {
            return switch (line.target()) {
                case OfItem named -> Set.of(Objects.requireNonNull(item));
                case OfOre named -> OreDictionary.getOres(named.ore(), false).stream().map(ItemStack::getItem)
                    .collect(Collectors.toUnmodifiableSet());
                case OfEffect named -> Set.of();
            };
        }

        /**
         * Whether the entry, and not a stack of it, has the paid time: items are used up, and a fluid's container may
         * change item as it is drained.
         */
        boolean paysAsOne() {
            return line.spend() != null && (line.spend().kind() == Kind.ITEMS || line.spend().kind() == Kind.FLUID);
        }

        /** Whether the stack is one that pays for itself and so counts among the entry's stacks. */
        boolean canHoldPrice(ItemStack stack) {
            return Objects.requireNonNull(line.spend()).kind() != Kind.ENERGY
                || stack.getCapability(CapabilityEnergy.ENERGY, null) != null;
        }

        /**
         * Covers this step. The periods that start in it are paid for first, all of them or none. Without the price the
         * step is covered only where time is left over, which is then used up. What is left of a period stays with the
         * player's loads.
         *
         * @param index which of the player's stacks for this entry it is, where each pays for itself; 0 where the entry
         *     pays as one
         * @param pay pays for that many periods, or takes nothing and says false
         */
        private Cover cover(Need need, PlayerLoads loads, int index, IntPredicate pay) {
            int everyTicks = Objects.requireNonNull(line.spend()).everyTicks();
            int left = Math.min(loads.timeLeft(line.id(), index), everyTicks);
            if (left < need.ticks()) {
                int periods = Math.ceilDiv(need.ticks() - left, everyTicks);
                if (!pay.test(periods)) {
                    if (left == 0) return Cover.none();
                    loads.setTimeLeft(line.id(), index, 0);
                    return line.cover();
                }
                left += periods * everyTicks;
            }
            loads.setTimeLeft(line.id(), index, left - need.ticks());
            return line.cover();
        }

        /**
         * A stack that pays for itself, in durability or energy. An unbreakable stack of a durability entry covers for
         * ever and spends nothing. That is intended: such stacks cannot be made in survival.
         */
        Cover cover(Need need, ItemStack stack, PlayerLoads loads, int index) {
            Spend spend = Objects.requireNonNull(line.spend());
            if (spend.kind() == Kind.DURABILITY) {
                if (stack.getMaxDamage() <= 0) {
                    throw new IllegalStateException(stack.getItem().getRegistryName() + " has no durability to spend");
                }
            } else if (stack.getCount() != 1) {
                // A capability holds one item's content, so a pile of them cannot pay.
                return Cover.none();
            }
            return cover(need, loads, index, periods -> {
                long price = (long) periods * spend.amount();
                return switch (spend.kind()) {
                    case DURABILITY -> {
                        stack.damageItem((int) Math.min(price, stack.getMaxDamage() + 1L), need.player());
                        yield true;
                    }
                    case ENERGY -> payEnergy(stack, Math.toIntExact(price));
                    case ITEMS, FLUID -> throw new IllegalStateException(spend.kind() + " is not paid by one stack");
                };
            });
        }

        /**
         * An entry that pays as one, from the given stacks in their order. Items are used up, however many stacks that
         * takes. Fluid comes from the first container that gives the whole price.
         *
         * @param putBack puts a fluid's container into the slot of the stack at that place in the list
         */
        Cover cover(Need need, List<ItemStack> stacks, ObjIntConsumer<ItemStack> putBack, PlayerLoads loads) {
            Spend spend = Objects.requireNonNull(line.spend());
            return cover(need, loads, 0, periods -> {
                long price = (long) periods * spend.amount();
                if (spend.kind() == Kind.FLUID) {
                    for (int at = 0; at < stacks.size(); at++) {
                        int slot = at;
                        if (payFluid(stacks.get(at), Math.toIntExact(price), other -> putBack.accept(other, slot))) {
                            return true;
                        }
                    }
                    return false;
                }
                if (stacks.stream().mapToLong(ItemStack::getCount).sum() < price) return false;
                for (ItemStack stack : stacks) {
                    int taken = (int) Math.min(price, stack.getCount());
                    stack.shrink(taken);
                    price -= taken;
                }
                return true;
            });
        }

        /** A handler that gives less than it said it would is a failing answer. */
        private static boolean payEnergy(ItemStack stack, int price) {
            IEnergyStorage energy = stack.getCapability(CapabilityEnergy.ENERGY, null);
            if (energy == null || energy.extractEnergy(price, true) != price) return false;
            int given = energy.extractEnergy(price, false);
            if (given != price) {
                throw new IllegalStateException(stack.getItem().getRegistryName() + " offered " + price
                    + " Forge Energy and gave " + given);
            }
            return true;
        }

        private boolean payFluid(ItemStack stack, int price, Consumer<ItemStack> putBack) {
            // A capability holds one item's content, so a pile of them cannot pay.
            if (stack.getCount() != 1) return false;
            IFluidHandlerItem tank = stack.getCapability(CapabilityFluidHandler.FLUID_HANDLER_ITEM_CAPABILITY, null);
            if (tank == null) return false;
            var wanted = new FluidStack(Objects.requireNonNull(fluid), price);
            FluidStack there = tank.drain(wanted, false);
            if (there == null || there.amount != price) return false;
            FluidStack drained = tank.drain(wanted, true);
            putBack.accept(tank.getContainer());
            int given = drained == null ? 0 : drained.amount;
            if (given != price) {
                throw new IllegalStateException(tank.getContainer().getItem().getRegistryName() + " offered " + price
                    + " mB and gave " + given);
            }
            return true;
        }
    }

    private static final DocumentLoader<List<Line>> LOADER = new DocumentLoader<>(
        new DocumentLoader.Limits(MAX_BYTES, 0, 0), "orthlib:challenge-answers", VERSION, AnswerFile::decode, List.of());

    private final Logger log;
    private List<Entry> entries = List.of();
    private Optional<Set<String>> ids = Optional.empty();

    AnswerFile(Logger log) {
        this.log = log;
    }

    /** The entries in use: an immutable list, a new one after each file that was read. */
    List<Entry> entries() {
        return entries;
    }

    /**
     * The ids of every entry the file has, those with an unknown item included. Empty where the file was not read
     * without an error the last time, as nothing is known then of what it no longer has.
     */
    Optional<Set<String>> ids() {
        return ids;
    }

    /** Reads the file, and writes the empty one where there is none. */
    void load(Path file) {
        ids = Optional.empty();
        try {
            if (!Files.exists(file)) {
                Files.createDirectories(file.getParent());
                AtomicFiles.replace(file, EMPTY.getBytes(StandardCharsets.UTF_8), MAX_BYTES);
            }
            switch (LOADER.load(file)) {
                case DecodeResult.Success<DocumentLoader.Loaded<List<Line>>> read -> {
                    List<Line> lines = read.value().value();
                    entries = resolve(lines);
                    ids = Optional.of(lines.stream().map(Line::id).collect(Collectors.toUnmodifiableSet()));
                }
                case DecodeResult.Rejected<DocumentLoader.Loaded<List<Line>>> broken ->
                    log.error("{} is not used, at {}: {}. The {} answers read before stay", file.getFileName(),
                        broken.problem().path(), broken.problem().message(), entries.size());
            }
        } catch (IOException failure) {
            log.error("{} could not be read. The {} answers read before stay", file.getFileName(), entries.size(), failure);
        }
    }

    private List<Entry> resolve(List<Line> lines) {
        var found = new ArrayList<Entry>();
        for (Line line : lines) {
            Entry entry = resolve(line);
            if (entry != null) found.add(entry);
        }
        return List.copyOf(found);
    }

    /** The entry with its names looked up, or null after logging why it is skipped. */
    private @Nullable Entry resolve(Line line) {
        Item item = null;
        Potion effect = null;
        switch (line.target()) {
            case OfItem named -> {
                item = Item.REGISTRY.getObject(new ResourceLocation(named.item()));
                if (item == null) return skipped("there is no item {}", named.item());
                if (named.meta() != ANY && new ItemStack(item, 1, named.meta()).getMaxDamage() > 0) {
                    return skipped("the variant number of {} is its wear, so its meta must be \"any\"", named.item());
                }
            }
            case OfOre named -> {
                // Asked in this order, as asking for the items of a new name registers it.
                if (!OreDictionary.doesOreNameExist(named.ore())
                        || OreDictionary.getOres(named.ore(), false).isEmpty()) {
                    return skipped("no item has the ore name \"{}\"", named.ore());
                }
            }
            case OfEffect named -> {
                effect = Potion.getPotionFromResourceLocation(named.effect());
                if (effect == null) return skipped("there is no effect {}", named.effect());
            }
        }
        Fluid fluid = null;
        if (line.spend() != null && line.spend().kind() == Kind.FLUID) {
            fluid = FluidRegistry.getFluid(line.spend().fluid());
            if (fluid == null) return skipped("there is no fluid \"{}\"", line.spend().fluid());
        }
        return new Entry(line, item, effect, fluid);
    }

    private @Nullable Entry skipped(String why, String name) {
        log.warn("Challenge answer skipped: " + why, name);
        return null;
    }

    static DecodeResult<DocumentLoader.Loaded<List<Line>>> read(InputStream source) throws IOException {
        return LOADER.load(source);
    }

    private static DocumentLoader.Versioned<List<Line>> decode(InputStream bytes) throws IOException {
        var budget = new DecodeBudget(LIMITS);
        var reader = new JsonReader(new BoundedReader(DocumentLoader.utf8Reader(bytes), budget));
        reader.setStrictness(Strictness.STRICT);
        JsonElement document;
        try {
            document = tree(reader, budget, 0, DecodePath.ROOT);
            if (reader.peek() != JsonToken.END_DOCUMENT) throw problem(DecodePath.ROOT, "Content after the end");
        } catch (MalformedJsonException | EOFException | IllegalStateException | NumberFormatException notJson) {
            throw problem(DecodePath.ROOT, "Not JSON, near " + reader.getPath());
        }
        var root = new Node(DecodePath.ROOT, document);
        int version = root.field("version").integer(0, Integer.MAX_VALUE);
        if (version != VERSION) {
            throw new DecodeException(new DecodeProblem(DecodeProblem.Code.UNSUPPORTED_VERSION,
                DecodePath.ROOT.field("version"), "This OrthLib reads version " + VERSION));
        }
        root.allow("version", "notes", "answers");
        var lines = new ArrayList<Line>();
        var ids = new HashMap<String, Integer>();
        for (Node node : root.field("answers").elements()) lines.add(line(node, ids));
        return new DocumentLoader.Versioned<>(version, List.copyOf(lines));
    }

    private static Line line(Node node, Map<String, Integer> ids) throws DecodeException {
        List<String> named = Stream.of("item", "ore", "effect").filter(node.object()::has).toList();
        if (named.size() != 1) throw node.invalid("Expected exactly one of item, ore and effect");
        Target target;
        String name;
        switch (named.getFirst()) {
            case "item" -> {
                node.allow("item", "meta", "where", "challenge", "share", "spend");
                String item = id(node.field("item"), "Expected modid:item in lowercase");
                Node metaNode = node.field("meta");
                int meta = metaNode.isString("any") ? ANY : metaNode.integer(0, MAX_META);
                target = new OfItem(item, meta);
                name = item + " " + (meta == ANY ? "any" : meta);
            }
            case "ore" -> {
                node.allow("ore", "where", "challenge", "share", "spend");
                String ore = node.field("ore").string();
                target = new OfOre(ore);
                // No item id has a space, so no item entry has the same name.
                name = "ore " + ore;
            }
            default -> {
                node.allow("effect", "challenge", "share");
                String effect = id(node.field("effect"), "Expected a potion id such as modid:potion in lowercase");
                target = new OfEffect(effect);
                name = "effect " + effect;
            }
        }
        boolean stacks = !(target instanceof OfEffect);
        var where = new LinkedHashSet<BodyPlace>();
        if (stacks) {
            for (Node place : node.field("where").elements()) {
                where.add(BodyPlace.named(place.string()).orElseThrow(
                    () -> place.invalid("Expected head, chest, legs, feet, hands or inventory")));
            }
            if (where.isEmpty()) throw node.field("where").invalid("Expected at least one place");
        }
        ChallengeKey challenge;
        try {
            challenge = new ChallengeKey(node.field("challenge").string());
        } catch (IllegalArgumentException notAKey) {
            throw node.field("challenge").invalid("Expected a challenge such as orthlib:air");
        }
        double share = node.field("share").number();
        if (!(share > 0 && share <= 1)) throw node.field("share").invalid("A share is above 0 and at most 1");
        Spend spend = stacks ? spend(node.field("spend")) : null;
        String id = name + " " + challenge.key();
        if (stacks) id += " " + where.stream().map(BodyPlace::name).sorted().collect(Collectors.joining(","));
        int same = ids.merge(id, 1, Integer::sum);
        return new Line(same == 1 ? id : id + " " + same, target, Set.copyOf(where), challenge, Cover.blocks(share),
            spend);
    }

    private static String id(Node node, String expected) throws DecodeException {
        String id = node.string();
        if (!id.matches("[a-z0-9_.-]+:[^\\s:]+")) throw node.invalid(expected);
        return id;
    }

    private static Spend spend(Node node) throws DecodeException {
        List<String> kinds = Stream.of("durability", "items", "energy", "fluid").filter(node.object()::has).toList();
        if (kinds.size() != 1) throw node.invalid("Expected exactly one of durability, items, energy and fluid");
        String key = kinds.getFirst();
        if (key.equals("fluid")) node.allow("fluid", "amount", "everyTicks");
        else node.allow(key, "everyTicks");
        int everyTicks = node.field("everyTicks").integer(1, MAX_PERIOD);
        return switch (key) {
            case "durability" -> new Spend(Kind.DURABILITY, node.field(key).integer(1, MAX_PRICE), everyTicks, "");
            case "items" -> new Spend(Kind.ITEMS, node.field(key).integer(1, MAX_PRICE), everyTicks, "");
            case "energy" -> new Spend(Kind.ENERGY, node.field(key).integer(1, MAX_ENERGY), everyTicks, "");
            default -> {
                String fluid = node.field("fluid").string();
                yield new Spend(Kind.FLUID, node.field("amount").integer(1, MAX_PRICE), everyTicks, fluid);
            }
        };
    }

    private static JsonElement tree(JsonReader reader, DecodeBudget budget, int depth, DecodePath path)
            throws IOException {
        budget.node(depth, path);
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    if (object.has(key)) throw problem(path.field(key), "The key is there twice");
                    object.add(key, tree(reader, budget, depth + 1, path.field(key)));
                }
                reader.endObject();
                yield object;
            }
            case BEGIN_ARRAY -> {
                var array = new JsonArray();
                reader.beginArray();
                while (reader.hasNext()) array.add(tree(reader, budget, depth + 1, path.index(array.size())));
                reader.endArray();
                yield array;
            }
            case NUMBER -> {
                String number = reader.nextString();
                budget.numberLength(number.length(), path);
                yield new JsonPrimitive(new BigDecimal(number));
            }
            case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
            case NULL -> {
                reader.nextNull();
                yield JsonNull.INSTANCE;
            }
            default -> {
                String text = reader.nextString();
                budget.stringLength(text.length(), path);
                yield new JsonPrimitive(text);
            }
        };
    }

    private static DecodeException problem(DecodePath path, String message) {
        return new DecodeException(new DecodeProblem(DecodeProblem.Code.INVALID_VALUE, path, message));
    }

    /** One place in the document, whose path is in every message. */
    private record Node(DecodePath path, JsonElement value) {

        DecodeException invalid(String message) {
            return problem(path, message);
        }

        Node field(String key) throws DecodeException {
            JsonElement child = object().get(key);
            if (child == null) {
                throw new DecodeException(new DecodeProblem(DecodeProblem.Code.MISSING, path.field(key), "It is missing"));
            }
            return new Node(path.field(key), child);
        }

        void allow(String... keys) throws DecodeException {
            for (String key : object().keySet()) {
                if (!Set.of(keys).contains(key)) throw problem(path.field(key), "This version has no such key");
            }
        }

        JsonObject object() throws DecodeException {
            if (value instanceof JsonObject object) return object;
            throw invalid("Expected an object");
        }

        List<Node> elements() throws DecodeException {
            if (!(value instanceof JsonArray array)) throw invalid("Expected a list");
            var nodes = new ArrayList<Node>();
            for (JsonElement element : array) nodes.add(new Node(path.index(nodes.size()), element));
            return nodes;
        }

        boolean isString(String text) {
            return value instanceof JsonPrimitive primitive && primitive.isString() && primitive.getAsString().equals(text);
        }

        String string() throws DecodeException {
            if (value instanceof JsonPrimitive primitive && primitive.isString()) return primitive.getAsString();
            throw invalid("Expected text");
        }

        double number() throws DecodeException {
            if (value instanceof JsonPrimitive primitive && primitive.isNumber()) return primitive.getAsDouble();
            throw invalid("Expected a number");
        }

        int integer(int least, int most) throws DecodeException {
            double number = number();
            if (number != Math.rint(number) || number < least || number > most) {
                throw invalid("Expected a whole number from " + least + " to " + most);
            }
            return (int) number;
        }
    }
}
