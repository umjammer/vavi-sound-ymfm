package adpcmtest;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;


/**
 * Port of examples/adpcmtest/mem_rw*.cpp.
 */
class AdpcmTest {

    private static List<String> normalize(String text) {
        return text.lines()
                .map(line -> line.trim().replaceAll("\\s+", " "))
                .collect(Collectors.toList());
    }

    private static void assertMatchesExpected(String resourceName, String actual) throws IOException {
        try (InputStream is = AdpcmTest.class.getResourceAsStream("/adpcmtest/" + resourceName)) {
            assertNotNull(is, "Missing resource: " + resourceName);
            String expected = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(normalize(expected), normalize(actual));
        }
    }

    // ---- mem_rw ----

    private static void test_mem_read_start(AdpcmTester rs, int start1, int start2, int stop, int count1, int count2, String msg) {
        rs.msg(msg);
        rs.out(0x10, 0x00).out(0x10, 0x80);
        rs.out(0x00, 0x20).out(0x01, 0x02);
        rs.out(0x02, start1 & 0xff).out(0x03, (start1 >> 8) & 0xff);
        rs.out(0x04, stop & 0xff).out(0x05, (stop >> 8) & 0xff);
        rs.nl();
        rs.mrd(count1).nl();
        rs.out(0x02, start2 & 0xff).out(0x03, (start2 >> 8) & 0xff);
        rs.mrd(count2).nl();
        rs.out(0x00, 0x00).out(0x10, 0x80).nl();
    }

    private static void test_mem_read_stop(AdpcmTester rs, int start, int stop1, int stop2, int count1, int count2, String msg) {
        rs.msg(msg);
        rs.out(0x10, 0x00).out(0x10, 0x80);
        rs.out(0x00, 0x20).out(0x01, 0x02);
        rs.out(0x02, start & 0xff).out(0x03, (start >> 8) & 0xff);
        rs.out(0x04, stop1 & 0xff).out(0x05, (stop1 >> 8) & 0xff);
        rs.nl();
        rs.mrd(count1).nl();
        rs.out(0x04, stop2 & 0xff).out(0x05, (stop2 >> 8) & 0xff);
        rs.mrd(count2).nl();
        rs.out(0x00, 0x00).out(0x10, 0x80).nl();
    }

    private static void test_mem_read_write(AdpcmTester rs, int start, int stop, int count1, int count2, String msg) {
        rs.msg(msg);
        rs.out(0x10, 0x00).out(0x10, 0x80);
        rs.out(0x00, 0x20).out(0x01, 0x02);
        rs.out(0x02, start & 0xff).out(0x03, (start >> 8) & 0xff);
        rs.out(0x04, stop & 0xff).out(0x05, (stop >> 8) & 0xff);
        rs.nl();
        rs.mrd(count1).nl();
        rs.out(0x08, 0xcc).stat();
        rs.mrd(count2).nl();
        rs.out(0x00, 0x00).out(0x10, 0x80).nl();
    }

    @Test
    void mem_rw() throws Exception {
        AdpcmTester rs = new AdpcmTester();

        rs.seq_mem_limit(0xffff);
        rs.seq_mem_write(0x0000, 0x0000, 0x00, 32, "WRITE ADDRESS 0000-0000 (00-1F)");
        rs.seq_mem_write(0x0fff, 0x1000, 0x40, 64, "WRITE ADDRESS 0fff-1000 (40-7F)");
        rs.seq_mem_write(0x0fff, 0x0fff, 0x80, 64, "WRITE ADDRESS 0fff-0xfff x 2 (80-9F/A0-BF)");
        rs.seq_mem_write(0x1fff, 0x1fff, 0xc0, 32, "WRITE ADDRESS 1fff-1fff (C0-DF)");

        rs.seq_mem_read(0x0000, 0x0000, 34, "READ ADDRESS 0000-0000");
        rs.seq_mem_read(0x0fff, 0x1000, 66, "READ ADDRESS 0fff-1000");
        rs.seq_mem_read(0x0fff, 0x0fff, 68, "READ ADDRESS 0fff-0xfff x 2");
        test_mem_read_start(rs, 0x0fff, 0x1000, 0x1000, 1, 66 + 34 - 1, "READ ADDRESS 0fff- CHANGE START(1)");
        test_mem_read_start(rs, 0x0fff, 0x1000, 0x1000, 10, 66 + 34 - 10, "READ ADDRESS 0fff- CHANGE START(10)");
        test_mem_read_start(rs, 0x0fff, 0x0000, 0x1000, 10, 66 + 34 - 10, "READ ADDRESS 0fff- CHANGE START(10/RESET)");
        rs.reset();
        test_mem_read_stop(rs, 0x0fff, 0x0fff, 0x1000, 10, 66 + 66 - 10, "READ ADDRESS 0fff- CHANGE STOP");
        rs.seq_mem_read(0x1fff, 0x1fff, 34, "READ ADDRESS 1fff-1fff");

        rs.msg("READ / WRITE MIX");
        rs.reset();
        test_mem_read_write(rs, 0x0000, 0x0000, 10, 68 - 10 - 1, "READ ADDRESS 0000-0000 (10 WRITE)");

        assertMatchesExpected("mem_rw.txt", rs.getOutput());
    }

    // ---- mem_rw13 & mem_rw14 ----

    private static void test_seq_mem_read(AdpcmTester self, int control1, int start, int stop, int count, String msg) {
        self.msg(msg);
        self.out(0x10, 0x00).out(0x10, 0x80);
        self.out(0x00, control1).out(0x01, 0x02);
        self.out(0x02, start & 0xff).out(0x03, (start >> 8) & 0xff);
        self.out(0x04, stop & 0xff).out(0x05, (stop >> 8) & 0xff);
        self.nl();
        self.mrd(count).nl();
        self.out(0x00, 0x00).out(0x10, 0x80).nl();
    }

    @Test
    void mem_rw13() throws Exception {
        AdpcmTester rs = new AdpcmTester();

        rs.reset();

        rs.seq_mem_limit(0xffff);
        rs.seq_mem_write(0x0000, 0x0001, 0x00, 64, "1. WRITE ADDRESS 0000-0001 (00-3F)");
        rs.seq_mem_write(0x0fff, 0x0fff, 0xA0, 32, "2. WRITE ADDRESS 0fff-0fff (A0-BF)");

        int testno = 3;
        int[] ivals = {1, 2, 3, 4, 31, 32, 33, 34, 35, 36, 37};
        for (int i : ivals) {
            rs.reset();
            test_seq_mem_read(rs, 0x20, 0x0000, 0x0000, i, "%d. READ ADDRESS 0000-0000 (%dB)".formatted(testno, i));
            testno += 1;
            rs.reset();
            rs.seq_mem_read(0x0fff, 0x0fff, 32 + 2, "%d. READ ADDRESS 0fff-0fff (DUMMY READ TEST)".formatted(testno));
            testno += 1;
        }

        assertMatchesExpected("mem_rw13.txt", rs.getOutput());
    }

    @Test
    void mem_rw14() throws Exception {
        AdpcmTester rs = new AdpcmTester();

        rs.reset();

        rs.seq_mem_limit(0xffff);
        rs.seq_mem_write(0x0000, 0x0001, 0x00, 64, "1. WRITE ADDRESS 0000-0001 (00-3F)");
        rs.seq_mem_write(0x0fff, 0x0fff, 0xA0, 32, "2. WRITE ADDRESS 0fff-0fff (A0-BF)");

        int testno = 3;
        int[] ivals = {1, 2, 3, 4, 31, 32, 33, 34, 35, 36, 37};
        for (int i : ivals) {
            rs.reset();
            test_seq_mem_read(rs, 0x30, 0x0000, 0x0000, i, "%d. READ ADDRESS 0000-0000 (%dB) (REPEAT=1)".formatted(testno, i));
            testno += 1;
            rs.reset();
            rs.seq_mem_read(0x0fff, 0x0fff, 32 + 2, "%d. READ ADDRESS 0fff-0fff (DUMMY READ TEST)".formatted(testno));
            testno += 1;
        }

        assertMatchesExpected("mem_rw14.txt", rs.getOutput());
    }

    // ---- mem_rw15 ----

    private static void test_mem_write(AdpcmTester self, int start, int stop, int data, int count, String msg) {
        int control1 = 0x70; // REPEAT(bit.4 = 1)
        self.msg(msg);
        self.out(0x10, 0x00).out(0x10, 0x80);
        self.out(0x00, control1).out(0x01, 0x02);
        self.out(0x02, start & 0xff).out(0x03, (start >> 8) & 0xff);
        self.out(0x04, stop & 0xff).out(0x05, (stop >> 8) & 0xff);
        self.nl();
        self.mwr(data, count).nl();
        self.out(0x00, 0x00).out(0x10, 0x80).nl();
    }

    @Test
    void mem_rw15() throws Exception {
        AdpcmTester rs = new AdpcmTester();

        rs.seq_mem_limit(0xffff);
        rs.reset();
        test_mem_write(rs, 0x0000, 0x0000, 0x00, 32, "1. WRITE ADDRESS 0000-0000 (00-1F)");

        int testno = 2;
        for (int i = 0; i < 4; i++) {
            rs.reset();
            test_mem_write(rs, 0x0fff, 0x0fff, 0x40, 32 + i, "%d. WRITE ADDRESS 0fff-0fff (40-5F...) (%dB)".formatted(testno, 32 + i));
            testno += 1;
            rs.reset();
            rs.seq_mem_read(0x0000, 0x0000, 34, "%d. READ ADDRESS 0000-0000".formatted(testno));
            testno += 1;
        }

        rs.reset();
        rs.seq_mem_read(0x0fff, 0x0fff, 34, "%d. READ ADDRESS 0fff-0fff".formatted(testno));

        assertMatchesExpected("mem_rw15.txt", rs.getOutput());
    }
}
