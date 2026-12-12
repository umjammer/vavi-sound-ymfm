package adpcmtest;

import java.util.Arrays;
import java.util.Random;

import vavi.sound.ymfm.Opn.Ym2608;
import vavi.sound.ymfm.YmFm;


/**
 * Port of examples/adpcmtest/adpcm_tester.h.
 */
public class AdpcmTester extends YmFm.Interface {

    private static final boolean PRINT_READS = false;
    private static final boolean PRINT_WRITES = false;

    private final Ym2608 m_chip;
    private final byte[] m_memory = new byte[0x4_0000];
    private final StringBuilder out = new StringBuilder();
    private final Random random = new Random();

    public AdpcmTester() {
        m_chip = new Ym2608(this);
        reset();
        Arrays.fill(m_memory, (byte) 0x80);
    }

    public String getOutput() {
        return out.toString();
    }

    public AdpcmTester out(int reg, int data) {
        out.append("O%02X:%02X ".formatted(reg & 0xff, data & 0xff));
        m_chip.write_address_hi(reg & 0xff);
        m_chip.write_data_hi(data & 0xff);
        return this;
    }

    public AdpcmTester inp(int reg) {
        m_chip.write_address_hi(reg & 0xff);
        int result = m_chip.read_data_hi() & 0xff;
        out.append("I%02X:%02X ".formatted(reg & 0xff, result));
        return this;
    }

    public AdpcmTester stat() {
        out.append("S%02X    ".formatted(m_chip.read_status_hi() & 0xff));
        return this;
    }

    public AdpcmTester nl() {
        out.append('\n');
        return this;
    }

    public AdpcmTester msg(String string) {
        out.append("\n%s\n".formatted(string));
        return this;
    }

    public AdpcmTester out0(int reg, int data) {
        out.append("O%02X:%02X ".formatted(reg & 0xff, data & 0xff));
        m_chip.write_address(reg & 0xff);
        m_chip.write_data(data & 0xff);
        return this;
    }

    public AdpcmTester inp0(int reg) {
        m_chip.write_address(reg & 0xff);
        int result = m_chip.read_data() & 0xff;
        out.append("I%02X:%02X ".formatted(reg & 0xff, result));
        return this;
    }

    public AdpcmTester stat0() {
        out.append("S%02X ".formatted(m_chip.read_status() & 0xff));
        return this;
    }

    public AdpcmTester poll_stat(double wait) {
        return this;
    }

    public AdpcmTester mwr(int data, int count) {
        data &= 0xff;
        for (int i = 0; i < count; i++) {
            m_chip.write_address_hi(8);
            m_chip.write_data_hi(data);
            int stat = m_chip.read_status_hi() & 0xff;
            m_chip.write_address_hi(0x10);
            m_chip.write_data_hi(0x80);
            out.append("W%02X:%02X ".formatted(data, stat));
            data = (data + 1) & 0xff;
        }
        return this;
    }

    public AdpcmTester mrd(int count) {
        for (int i = 0; i < count; i++) {
            m_chip.write_address_hi(8);
            int data = m_chip.read_data_hi() & 0xff;
            int stat = m_chip.read_status_hi() & 0xff;
            m_chip.write_address_hi(0x10);
            m_chip.write_data_hi(0x80);
            out.append("R%02X:%02X ".formatted(data, stat));
        }
        return this;
    }

    public AdpcmTester reset() {
        return out(0x00, 0x01).out(0x00, 0x00).nl();
    }

    public AdpcmTester seq_mem_limit(int adr) {
        return out(0x0c, adr & 0xff).out(0x0d, (adr >> 8) & 0xff);
    }

    public AdpcmTester seq_mem_write(int start, int stop, int data, int count, String _msg) {
        msg(_msg);
        out(0x10, 0x00).out(0x10, 0x80);
        out(0x00, 0x60).out(0x01, 0x02);
        out(0x02, start & 0xff).out(0x03, (start >> 8) & 0xff);
        out(0x04, stop & 0xff).out(0x05, (stop >> 8) & 0xff);
        nl();
        mwr(data, count).nl();
        return out(0x00, 0x00).out(0x10, 0x80).nl();
    }

    public AdpcmTester seq_mem_read(int start, int stop, int count, String _msg) {
        msg(_msg);
        out(0x10, 0x00).out(0x10, 0x80);
        out(0x00, 0x20).out(0x01, 0x02);
        out(0x02, start & 0xff).out(0x03, (start >> 8) & 0xff);
        out(0x04, stop & 0xff).out(0x05, (stop >> 8) & 0xff);
        nl();
        mrd(count).nl();
        return out(0x00, 0x00).out(0x10, 0x80).nl();
    }

    public AdpcmTester seq_mem_fill(int start, int stop, int data, int count, String _msg) {
        msg(_msg);
        out(0x10, 0x00).out(0x10, 0x80);
        out(0x00, 0x60).out(0x01, 0x02);
        out(0x02, start & 0xff).out(0x03, (start >> 8) & 0xff);
        out(0x04, stop & 0xff).out(0x05, (stop >> 8) & 0xff);
        nl();
        for (int i = 0; i < count; i++) {
            if (i % 16 == 0)
                out.append("\n%05x ".formatted(i));
            out(0x08, data);
        }
        return out(0x00, 0x00).out(0x10, 0x80).nl();
    }

    public AdpcmTester seq_mem_fill_pat(int start, int stop, byte[] pat, int patlen, int count, String _msg) {
        msg(_msg);
        out(0x10, 0x00).out(0x10, 0x80);
        out(0x00, 0x60).out(0x01, 0x02);
        out(0x02, start & 0xff).out(0x03, (start >> 8) & 0xff);
        out(0x04, stop & 0xff).out(0x05, (stop >> 8) & 0xff);
        nl();
        for (int i = 0; i < count; i++) {
            if (i % 16 == 0)
                out.append("\n%05x ".formatted(i));
            out(0x08, pat[i % patlen] & 0xff);
        }
        return out(0x00, 0x00).out(0x10, 0x80).nl();
    }

    public AdpcmTester seq_mem_fill_random(int start, int stop, int count, String _msg) {
        msg(_msg);
        out(0x10, 0x00).out(0x10, 0x80);
        out(0x00, 0x60).out(0x01, 0x02);
        out(0x02, start & 0xff).out(0x03, (start >> 8) & 0xff);
        out(0x04, stop & 0xff).out(0x05, (stop >> 8) & 0xff);
        nl();
        for (int i = 0; i < count; i++) {
            if (i % 16 == 0)
                out.append("\n%05x ".formatted(i));
            out(0x08, random.nextInt() & 0xff);
        }
        return out(0x00, 0x00).out(0x10, 0x80).nl();
    }

    public AdpcmTester seq_play(int start, int stop, int deltan, int volume, boolean repeat, String _msg) {
        msg(_msg);
        out(0x10, 0x00).out(0x10, 0x80);
        out(0x00, 0x20);
        out(0x01, 0xc2);
        out(0x02, start & 0xff).out(0x03, (start >> 8) & 0xff);
        out(0x04, stop & 0xff).out(0x05, (stop >> 8) & 0xff);
        out(0x09, deltan & 0xff).out(0x0a, (deltan >> 8) & 0xff);
        out(0x0b, volume);
        if (repeat)
            out(0x00, 0xb0);
        else
            out(0x00, 0xa0);
        return nl();
    }

    public AdpcmTester seq_stop(String _msg) {
        msg(_msg);
        out(0x00, 0xa1).poll_stat(0.1);
        return out(0x00, 0x00).poll_stat(0.1).out(0x10, 0x80).poll_stat(0.1).nl();
    }

    @Override
    public int ymfm_external_read(YmFm.AccessClass type, int address) {
        int val = m_memory[Integer.remainderUnsigned(address, m_memory.length)] & 0xff;
        if (PRINT_READS)
            out.append("(Read %X=%X) ".formatted(address, val));
        return val;
    }

    @Override
    public void ymfm_external_write(YmFm.AccessClass type, int address, int data) {
        if (PRINT_WRITES)
            out.append("(Write %X=%X) ".formatted(address, data & 0xff));
        m_memory[Integer.remainderUnsigned(address, m_memory.length)] = (byte) data;
    }
}
