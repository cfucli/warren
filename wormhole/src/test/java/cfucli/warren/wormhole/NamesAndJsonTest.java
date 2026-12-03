package cfucli.warren.wormhole;

import module java.base;
import cfucli.warren.wormhole.json.Json;
import cfucli.warren.wormhole.session.Codes;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NamesAndJsonTest {
    @Test
    void peerChosenNamesStayInsideTheFolder() {
        assertEquals("passwd", FileNames.safe("../../etc/passwd"));
        assertEquals("evil.exe", FileNames.safe("C:\\Windows\\evil.exe"));
        assertEquals("received", FileNames.safe(".."));
        assertEquals("_CON.txt", FileNames.safe("CON.txt"));
        assertEquals("a_b.txt", FileNames.safe("a:b.txt"));
        assertEquals("report", FileNames.safe("report. . "));
    }

    @Test
    void jsonRoundTrip() {
        var text = "{\"offer\": {\"file\": {\"filename\": \"a \\\"b\\\"\\n.txt\", \"filesize\": 12345678901}}, \"x\": [1, 2.5, true, null]}";
        var m = Json.parseObject(text);
        var file = Json.sub(Json.sub(m, "offer"), "file");
        assertEquals("a \"b\"\n.txt", Json.str(file, "filename"));
        assertEquals(12345678901L, Json.num(file, "filesize", -1));
        assertEquals(m, Json.parseObject(Json.write(m)));
    }

    @Test
    void codesLookRight() throws Exception {
        assertTrue(Codes.words(2).matches("[a-z]+-[a-z]+"));
        assertEquals("7", Codes.nameplate("7-crossover-clockwork"));
        assertThrows(WormholeException.class, () -> Codes.nameplate("crossover-clockwork"));
    }
}
