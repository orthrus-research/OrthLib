package dev.orthlib.minecraft.challenge;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.validation.DecodeResult;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AnswerFileTest {

    private static final String ENTRY = """
        { "item": "minecraft:iron_helmet", "meta": "any", "where": ["head", "hands"], "challenge": "orthlib:air",
          "share": 0.5, "spend": { "durability": 1, "everyTicks": 1 } }""";

    @TempDir
    Path folder;

    private final StepFixture.Log log = new StepFixture.Log();
    private final AnswerFile answers = new AnswerFile(log);

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    private static String file(String... entries) {
        return "{ \"version\": 1, \"answers\": [" + String.join(",", entries) + "] }";
    }

    private void load(String text) throws Exception {
        Path file = folder.resolve("answers.json");
        Files.writeString(file, text);
        answers.load(file);
    }

    @Test
    void aMissingFileIsWrittenEmptyWithItsNotes() throws Exception {
        Path file = folder.resolve("orthlib/challenge-answers.json");
        answers.load(file);
        assertEquals(List.of(), answers.entries());
        assertEquals(List.of(), log.lines);
        assertTrue(Files.readString(file).contains("block 75%"));
        answers.load(file);
        assertEquals(List.of(), log.lines);
    }

    @Test
    void theExamplesEntryIsRead() {
        answers.load(Path.of("src/challengeExample/challenge-answers.json"));
        assertEquals(List.of(), log.lines);
        assertSame(Items.IRON_HELMET, answers.entries().getFirst().item());
    }

    @Test
    void anEntryIsReadWhole() throws Exception {
        load(file(ENTRY, ENTRY.replace("iron_helmet", "wool").replace("\"any\"", "3")));
        assertEquals(List.of(), log.lines);
        var entry = answers.entries().getFirst();
        assertSame(Items.IRON_HELMET, entry.item());
        assertEquals(Set.of(BodyPlace.HEAD, BodyPlace.HANDS), entry.line().where());
        assertEquals(0.5, entry.line().cover().share());
        assertTrue(entry.matches(new ItemStack(Items.IRON_HELMET, 1, 9)));
        var wool = answers.entries().get(1);
        assertTrue(wool.matches(new ItemStack(wool.item(), 1, 3)));
        assertFalse(wool.matches(new ItemStack(wool.item(), 1, 4)));
    }

    @Test
    void equalEntriesHaveNamesOfTheirOwn() throws Exception {
        load(file(ENTRY, ENTRY));
        assertEquals(2, answers.entries().stream().map(entry -> entry.line().id()).distinct().count());
    }

    @Test
    void unknownItemsAreLoggedAndSkipped() throws Exception {
        load(file(ENTRY.replace("minecraft:iron_helmet", "gone:mask"), ENTRY.replace("\"any\"", "3"), ENTRY));
        assertEquals(1, answers.entries().size());
        assertEquals(2, log.lines.size(), log.lines.toString());
        assertTrue(log.lines.getFirst().contains("gone:mask"));
        assertEquals(3, answers.ids().orElseThrow().size(), "the file still has them");
    }

    @Test
    void aBrokenFileKeepsTheLastGoodOne() throws Exception {
        load(file(ENTRY));
        var before = answers.entries();
        load("{ \"version\": 1, \"answers\": [");
        assertSame(before, answers.entries());
        assertEquals(1, log.lines.size());
        assertEquals(Optional.empty(), answers.ids(), "what a broken file no longer has is not known");
        load(file(ENTRY));
        assertEquals(1, answers.ids().orElseThrow().size());
    }

    @Test
    void whatIsNotTheFormatIsRefusedWithItsPlace() throws Exception {
        for (String bad : List.of("", "[]", "{}", file(ENTRY) + "x", file(ENTRY).replace(": 1, \"answers", ": 2, \"answers"),
                file(ENTRY.replace("0.5", "0")), file(ENTRY.replace("0.5", "1.5")), file(ENTRY.replace("0.5", "NaN")),
                file(ENTRY.replace("\"head\", \"hands\"", "")), file(ENTRY.replace("\"hands\"", "\"tail\"")),
                file(ENTRY.replace("\"everyTicks\": 1", "\"everyTicks\": 0")),
                file(ENTRY.replace("\"durability\": 1", "\"durability\": 1.5")),
                file(ENTRY.replace("\"durability\"", "\"steam\"")),
                file(ENTRY.replace("\"share\": 0.5", "\"share\": 0.5, \"share\": 0.5")),
                file(ENTRY.replace("\"share\": 0.5", "\"share\": 0.5, \"other\": 1")),
                file(ENTRY.replace("minecraft:iron_helmet", "iron_helmet")), file(ENTRY.replace("orthlib:air", "air")))) {
            var result = AnswerFile.read(new ByteArrayInputStream(bad.getBytes(StandardCharsets.UTF_8)));
            assertInstanceOf(DecodeResult.Rejected.class, result, bad);
        }
    }
}
