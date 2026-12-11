// BSD 3-Clause License
//
// Copyright (c) 2021, Aaron Giles
// All rights reserved.
//
// Redistribution and use in source and binary forms, with or without
// modification, are permitted provided that the following conditions are met:
//
// 1. Redistributions of source code must retain the above copyright notice, this
//    list of conditions and the following disclaimer.
//
// 2. Redistributions in binary form must reproduce the above copyright notice,
//    this list of conditions and the following disclaimer in the documentation
//    and/or other materials provided with the distribution.
//
// 3. Neither the name of the copyright holder nor the names of its
//    contributors may be used to endorse or promote products derived from
//    this software without specific prior written permission.
//
// THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
// AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
// IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
// DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE
// FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
// DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
// SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
// CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
// OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
// OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.

package vavi.sound.ymfm;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.Arrays;

import vavi.sound.ymfm.YmFm.Debug;
import vavi.util.serdes.Element;
import vavi.util.serdes.Serdes;

import static java.lang.System.getLogger;
import static vavi.sound.ymfm.YmFm.AccessClass.ADPCM_A;
import static vavi.sound.ymfm.YmFm.AccessClass.ADPCM_B;
import static vavi.sound.ymfm.YmFm.Debug.log_keyon;
import static vavi.sound.ymfm.YmFm.bitfield;
import static vavi.sound.ymfm.YmFm.clamp;


abstract class Adpcm {

    private static final Logger logger = getLogger(Adpcm.class.getName());

    private Adpcm() {
    }

    //
    // INTERFACE CLASSES
    //

    //
    // ADPCM "A" REGISTERS
    //

    //
    // ADPCM-A register map:
    //
    //      System-wide registers:
    //           00 x------- Dump (disable=1) or keyon (0) control
    //              --xxxxxx Mask of channels to dump or keyon
    //           01 --xxxxxx Total level
    //           02 xxxxxxxx Test register
    //        08-0D x------- Pan left
    //              -x------ Pan right
    //              ---xxxxx Instrument level
    //        10-15 xxxxxxxx Start address (low)
    //        18-1D xxxxxxxx Start address (high)
    //        20-25 xxxxxxxx End address (low)
    //        28-2D xxxxxxxx End address (high)
    //

    /** RegistersA */
    @Serdes
    protected static class RegistersA {

        // constants
        protected static final int OUTPUTS = 2;
        protected static final int CHANNELS = 6;
        protected static final int REGISTERS = 0x30;
        protected static final int ALL_CHANNELS = (1 << CHANNELS) - 1;

        /** Constructor */
        RegistersA() {
        }

        /**
         * Resets the register state.
         */
        public void reset() {
            Arrays.fill(m_regdata, 0, REGISTERS, 0);

            // initialize the pans to on by default, and max instrument volume;
            // some neogeo homebrews (for example ffeast) rely on this
            m_regdata[0x08] = m_regdata[0x09] = m_regdata[0x0a] =
                    m_regdata[0x0b] = m_regdata[0x0c] = m_regdata[0x0d] = (byte) 0xdf;
        }

        /**
         * Saves the data.
         */
        public void save(OutputStream os) throws IOException {
            Serdes.Util.serialize(this, os);
        }

        /**
         * Restores the data.
         */
        public void restore(InputStream is) throws IOException {
            Serdes.Util.deserialize(is, this);
        }

        /** map channel number to register offset */
        public static int channel_offset(int chNum) {
            assert (chNum < CHANNELS);
            return chNum;
        }

        // direct read/write access

        public void write(int index, int data) {
            m_regdata[index] = data;
        }

        // system-wide registers

        public final int dump() {
            return bitfield(m_regdata[0x00], 7);
        }

        public final int dump_mask() {
            return bitfield(m_regdata[0x00], 0, 6);
        }

        public final int total_level() {
            return bitfield(m_regdata[0x01], 0, 6);
        }

        public final int test() {
            return m_regdata[0x02];
        }

        // per-channel registers

        public final int ch_pan_left(int chOffs) {
            return bitfield(m_regdata[chOffs + 0x08], 7);
        }

        public final int ch_pan_right(int chOffs) {
            return bitfield(m_regdata[chOffs + 0x08], 6);
        }

        public final int ch_instrument_level(int chOffs) {
            return bitfield(m_regdata[chOffs + 0x08], 0, 5);
        }

        public final int ch_start(int chOffs) {
            return m_regdata[chOffs + 0x10] | (m_regdata[chOffs + 0x18] << 8);
        }

        public final int ch_end(int chOffs) {
            return m_regdata[chOffs + 0x20] | (m_regdata[chOffs + 0x28] << 8);
        }

        // per-channel writes

        public void write_start(int chOffs, int address) {
            write(chOffs + 0x10, address & 0xff);
            write(chOffs + 0x18, (address & 0xff00) >> 8);
        }

        public void write_end(int chOffs, int address) {
            write(chOffs + 0x20, address & 0xff);
            write(chOffs + 0x28, (address & 0xff00) >> 8);
        }

        // internal state

        /** register data */
        @Element(sequence = 1)
        private final int[] m_regdata = new int[REGISTERS];
    }

    //
    // ADPCM "A" CHANNEL
    //

    /** ChannelA */
    @Serdes
    static class ChannelA {

        /**
         * Constructor.
         */
        public ChannelA(Adpcm.EngineA owner, int chOffs, int addrShift) {
            m_chOffs = chOffs;
            m_address_shift = addrShift;
            m_playing = false;
            m_curNibble = 0;
            m_curByte = 0;
            m_curAddress = 0;
            m_accumulator = 0;
            m_step_index = 0;
            m_regs = owner.regs();
            m_owner = owner;
        }

        /**
         * Resets the channel state.
         */
        public void reset() {
            m_playing = false;
            m_curNibble = 0;
            m_curByte = 0;
            m_curAddress = 0;
            m_accumulator = 0;
            m_step_index = 0;
        }

        /**
         * Saves the data.
         */
        public void save(OutputStream os) throws IOException {
            Serdes.Util.serialize(this, os);
        }

        /**
         * Restores the data.
         */
        public void restore(InputStream is) throws IOException {
            Serdes.Util.deserialize(is, this);
        }

        /**
         * Signals key on/off.
         */
        public void keyOnOff(boolean on) {
            // QUESTION: repeated key ons restart the sample?
            m_playing = on;
            if (m_playing) {
                m_curAddress = m_regs.ch_start(m_chOffs) << m_address_shift;
logger.log(Level.DEBUG, "adpcmA: %d".formatted(m_curAddress));
                m_curNibble = 0;
                m_curByte = 0;
                m_accumulator = 0;
                m_step_index = 0;

                // don't log masked channels
                if (((Debug.GLOBAL_ADPCM_A_CHANNEL_MASK >> m_chOffs) & 1) != 0)
                    log_keyon.log(Level.DEBUG, "KeyOn ADPCM-A%d: pan=%d%d start=%04X end=%04X level=%02X".formatted(
                            m_chOffs,
                            m_regs.ch_pan_left(m_chOffs),
                            m_regs.ch_pan_right(m_chOffs),
                            m_regs.ch_start(m_chOffs),
                            m_regs.ch_end(m_chOffs),
                            m_regs.ch_instrument_level(m_chOffs)));
            }
        }

        private static final int[] s_steps = {
                16, 17, 19, 21, 23, 25, 28,
                31, 34, 37, 41, 45, 50, 55,
                60, 66, 73, 80, 88, 97, 107,
                118, 130, 143, 157, 173, 190, 209,
                230, 253, 279, 307, 337, 371, 408,
                449, 494, 544, 598, 658, 724, 796,
                876, 963, 1060, 1166, 1282, 1411, 1552
        };

        private static final int[] s_step_inc = {-1, -1, -1, -1, 2, 5, 7, 9};

        /**
         * Masters clocking function.
         */
        public boolean clock() {
            // if not playing, just output 0
            if (!m_playing) {
                m_accumulator = 0;
                return false;
            }

            // if we're about to read nibble 0, fetch the data
            int data;
            if (m_curNibble == 0) {
                // stop when we hit the end address; apparently only low 20 bits are used for
                // comparison on the YM2610: this affects sample playback in some games, for
                // example twinspri character select screen music will skip some samples if
                // this is not correct
                //
                // note also: end address is inclusive, so wait until we are about to fetch
                // the sample just after the end before stopping; this is needed for nitd's
                // jump sound, for example
                int end = (m_regs.ch_end(m_chOffs) + 1) << m_address_shift;
                if (((m_curAddress ^ end) & 0xf_ffff) == 0) {
                    m_playing = false;
                    m_accumulator = 0;
                    return true;
                }

                m_curByte = m_owner.intf().ymfm_external_read(ADPCM_A, m_curAddress++);
                data = m_curByte >> 4;
                m_curNibble = 1;
            }

            // otherwise just extract from the previosuly-fetched byte
            else {
                data = m_curByte & 0xf;
                m_curNibble = 0;
            }

            // compute the ADPCM delta
            int delta = (2 * bitfield(data, 0, 3) + 1) * s_steps[m_step_index] / 8;
            if (bitfield(data, 3) != 0)
                delta = -delta;

            // the 12-bit accumulator wraps on the ym2610 and ym2608 (like the msm5205)
            m_accumulator = (m_accumulator + delta) & 0xfff;

            // adjust ADPCM step
            m_step_index = clamp(m_step_index + s_step_inc[bitfield(data, 0, 3)], 0, 48);

            return false;
        }

        /**
         * Returns the computed output value, with panning applied
         */
        //template<int NumOutputs>
        public final void output(YmFm.Output output) {
            // volume combines instrument and total levels
            int vol = (m_regs.ch_instrument_level(m_chOffs) ^ 0x1f) + (m_regs.total_level() ^ 0x3f);

            // if combined is maximum, don't add to outputs
            if (vol >= 63)
                return;

            // convert into a shift and a multiplier
            // QUESTION: verify this from other sources
            int mul = 15 - (vol & 7);
            int shift = 4 + 1 + (vol >> 3);

            // m_accumulator is a 12-bit value; shift up to sign-extend;
            // the downshift is incorporated into 'shift'
            int value = ((((short) (m_accumulator << 4)) * mul) >> shift) & ~3;

            // apply to left/right as appropriate
            if (output.getNumOutputs() == 1 || m_regs.ch_pan_left(m_chOffs) != 0)
                output.data[0] += value;
            if (output.getNumOutputs() > 1 && m_regs.ch_pan_right(m_chOffs) != 0)
                output.data[1] += value;
        }

        // internal state

        /** channel offset */
        private final int m_chOffs;
        /** address bits shift-left */
        private final int m_address_shift;
        /** currently playing? */
        @Element(sequence = 1)
        private boolean m_playing;
        /** index of the current nibble */
        @Element(sequence = 2)
        private int m_curNibble;
        /** current byte of data */
        @Element(sequence = 3)
        private int m_curByte;
        /** current address */
        @Element(sequence = 4)
        private int m_curAddress;
        /** accumulator */
        @Element(sequence = 5)
        private int m_accumulator;
        /** index in the stepping table */
        @Element(sequence = 6)
        private int m_step_index;
        /** reference to registers */
        private final Adpcm.RegistersA m_regs;
        /** reference to our owner */
        private final Adpcm.EngineA m_owner;
    }

    //
    // ADPCM "A" ENGINE
    //

    /** EngineA */
    protected static class EngineA {

        protected static final int CHANNELS = RegistersA.CHANNELS;

        /**
         * Constructor.
         */
        public EngineA(YmFm.Interface intf, int addrShift) {
            m_intf = intf;

            // create the channels
            for (int chNum = 0; chNum < CHANNELS; chNum++)
                m_channel[chNum] = new ChannelA(this, chNum, addrShift);
        }

        /**
         * Resets the engine state.
         */
        public void reset() {
            // reset register state
            m_regs.reset();

            // reset each channel
            for (var chan : m_channel)
                chan.reset();
        }

        /**
         * Saves the data.
         */
        public void save(OutputStream os) throws IOException {
            // save register state
            m_regs.save(os);

            // save channel state
            for (int chNum = 0; chNum < CHANNELS; chNum++)
                m_channel[chNum].save(os);
        }

        /**
         * Restores the data.
         */
        public void restore(InputStream is) throws IOException {
            // save register state
            m_regs.restore(is);

            // save channel state
            for (int chNum = 0; chNum < CHANNELS; chNum++)
                m_channel[chNum].restore(is);
        }

        /**
         * Master clocking function.
         */
        public int clock(int chanMask) {
            // clock each channel, setting a bit in result if it finished
            int result = 0;
            for (int chNum = 0; chNum < CHANNELS; chNum++)
                if (bitfield(chanMask, chNum) != 0)
                    if (m_channel[chNum].clock())
                        result |= 1 << chNum;

            // return the bitmask of completed samples
            return result;
        }

        /**
         * Master update function.
         */
        //template<int NumOutputs>
        public void output(YmFm.Output output, int chanMask) {
            // mask out some channels for debug purposes
            chanMask &= Debug.GLOBAL_ADPCM_A_CHANNEL_MASK;

            // compute the output of each channel
            for (int chNum = 0; chNum < CHANNELS; chNum++)
                if (bitfield(chanMask, chNum) != 0)
                    m_channel[chNum].output(output);
        }

        //template void EngineA.output<1>(Output<1> output, int chanMask);
        //template void EngineA.output<2>(Output<2> output, int chanMask);

        /**
         * Handles writes to the ADPCM-A registers.
         */
        public void write(int regNum, int data) {
            // store the raw value to the register array;
            // most writes are passive, consumed only when needed
            m_regs.write(regNum, data);

            // actively handle writes to the control register
            if (regNum == 0x00)
                for (int chNum = 0; chNum < CHANNELS; chNum++)
                    if (bitfield(data, chNum) != 0)
                        m_channel[chNum].keyOnOff(bitfield(~data, 7) != 0);
        }

        /** set the start/end address for a channel (for hardcoded YM2608 percussion) */
        public void set_start_end(int chNum, int start, int end) {
            int chOffs = RegistersA.channel_offset(chNum);
            m_regs.write_start(chOffs, start);
            m_regs.write_end(chOffs, end);
        }

        /** return a reference to our interface */
        public YmFm.Interface intf() {
            return m_intf;
        }

        /** return a reference to our registers */
        public Adpcm.RegistersA regs() {
            return m_regs;
        }

        // internal state

        /** reference to the interface */
        private final YmFm.Interface m_intf;
        /** array of channels */
        private final Adpcm.ChannelA[] m_channel = new Adpcm.ChannelA[CHANNELS];
        /** registers */
        private final Adpcm.RegistersA m_regs = new Adpcm.RegistersA();
    }

    //
    // ADPCM "B" REGISTERS
    //

    //
    // See https://github.com/hyano/opna-analyze/blob/main/doc/OPNA.md for details on ADPCM timing
    //
    // ADPCM-B register map:
    //
    //      System-wide registers:
    //           00 x------- Start of synthesis/analysis
    //              -x------ Record
    //              --x----- External/manual driving
    //              ---x---- Repeat playback
    //              ----x--- Speaker off
    //              -------x Reset
    //           01 x------- Pan left
    //              -x------ Pan right
    //              ----x--- Start conversion
    //              -----x-- DAC enable
    //              ------x- DRAM access (1=8-bit granularity; 0=1-bit)
    //              -------x RAM/ROM (1=ROM, 0=RAM)
    //           02 xxxxxxxx Start address (low)
    //           03 xxxxxxxx Start address (high)
    //           04 xxxxxxxx End address (low)
    //           05 xxxxxxxx End address (high)
    //           06 xxxxxxxx Prescale value (low)
    //           07 -----xxx Prescale value (high)
    //           08 xxxxxxxx CPU data/buffer
    //           09 xxxxxxxx Delta-N frequency scale (low)
    //           0a xxxxxxxx Delta-N frequency scale (high)
    //           0b xxxxxxxx Level control
    //           0c xxxxxxxx Limit address (low)
    //           0d xxxxxxxx Limit address (high)
    //           0e xxxxxxxx DAC data [YM2608/10]
    //           0f xxxxxxxx PCM data [YM2608/10]
    //           0e xxxxxxxx DAC data high [Y8950]
    //           0f xx------ DAC data low [Y8950]
    //           10 -----xxx DAC data exponent [Y8950]
    //

    /** RegistersB */
    @Serdes
    protected static class RegistersB {

        // constants

        protected static final int REGISTERS = 0x11;

        /** Constructor. */
        public RegistersB() {
        }

        /**
         * Resets the register state.
         */
        public void reset() {
            Arrays.fill(m_regData, 0, REGISTERS, 0);

            // default limit to wide open
            m_regData[0x0c] = m_regData[0x0d] = 0xff;
        }

        /**
         * Saves the data.
         */
        public void save(OutputStream os) throws IOException {
            Serdes.Util.serialize(this, os);
        }

        /**
         * Restores the data.
         */
        public void restore(InputStream is) throws IOException {
            Serdes.Util.deserialize(is, this);
        }

        // direct read/write access

        public int read(int index) {
            return m_regData[index];
        }

        public void write(int index, int data) {
            m_regData[index] = data;
        }

        // system-wide registers

        public final int execute() {
            return bitfield(m_regData[0x00], 7);
        }

        public final int record() {
            return bitfield(m_regData[0x00], 6);
        }

        public final int external() {
            return bitfield(m_regData[0x00], 5);
        }

        public final int repeat() {
            return bitfield(m_regData[0x00], 4);
        }

        public final int speaker() {
            return bitfield(m_regData[0x00], 3);
        }

        public final int resetflag() {
            return bitfield(m_regData[0x00], 0);
        }

        public final int pan_left() {
            return bitfield(m_regData[0x01], 7);
        }

        public final int pan_right() {
            return bitfield(m_regData[0x01], 6);
        }

        public final int start_conversion() {
            return bitfield(m_regData[0x01], 3);
        }

        public final int dac_enable() {
            return bitfield(m_regData[0x01], 2);
        }

        public final int dram_8bit() {
            return bitfield(m_regData[0x01], 1);
        }

        public final int rom_ram() {
            return bitfield(m_regData[0x01], 0);
        }

        public final int start() {
            return m_regData[0x02] | (m_regData[0x03] << 8);
        }

        public final int end() {
            return m_regData[0x04] | (m_regData[0x05] << 8);
        }

        public final int prescale() {
            return m_regData[0x06] | (bitfield(m_regData[0x07], 0, 3) << 8);
        }

        public final int cpudata() {
            return m_regData[0x08];
        }

        public final int delta_n() {
            return m_regData[0x09] | (m_regData[0x0a] << 8);
        }

        public final int level() {
            return m_regData[0x0b];
        }

        public final int limit() {
            return m_regData[0x0c] | (m_regData[0x0d] << 8);
        }

        public final int dac() {
            return m_regData[0x0e];
        }

        public final int pcm() {
            return m_regData[0x0f];
        }

        // internal state

        /** register data */
        @Element(sequence = 1)
        private final int[] m_regData = new int[REGISTERS];
    }

    //
    // ADPCM "B" CHANNEL
    //

    /** ChannelB */
    @Serdes
    protected static class ChannelB {

        static final int STEP_MIN = 127;
        static final int STEP_MAX = 24576;

        private static final int LATCH_ADDRESS = 0xffff_ffff;

        // publicly visible status bits
        public static final int STATUS_EOS = 0x01;
        public static final int STATUS_BRDY = 0x02;
        public static final int STATUS_PLAYING = 0x04;

        // internal status bits
        private static final int STATUS_EXTERNAL = STATUS_EOS | STATUS_BRDY | STATUS_PLAYING;
        private static final int STATUS_INTERNAL_DRAIN = 0x08;
        private static final int STATUS_INTERNAL_PLAYING = 0x10;
        private static final int STATUS_INTERNAL_SUPPRESS_WRITE = 0x20;

        /**
         * Constructor.
         */
        public ChannelB(Adpcm.EngineB owner, int addrShift) {
            m_address_shift = addrShift;
            m_status = STATUS_BRDY;
            m_buffer = 0;
            m_nibbles = 0;
            m_position = 0;
            m_curAddress = 0;
            m_accumulator = 0;
            m_output = 0;
            m_prev_output = 0;
            m_adpcm_step = STEP_MIN;
            m_regs = owner.regs();
            m_owner = owner;
        }

        /**
         * Resets the channel state.
         */
        public void reset() {
            m_status = STATUS_BRDY;
            m_buffer = 0;
            m_nibbles = 0;
            m_position = 0;
            m_curAddress = 0;
            m_accumulator = 0;
            m_output = 0;
            m_prev_output = 0;
            m_adpcm_step = STEP_MIN;
        }

        /**
         * Saves the data.
         */
        public void save(OutputStream os) throws IOException {
            Serdes.Util.serialize(this, os);
        }

        /**
         * Restores the data.
         */
        public void restore(InputStream is) throws IOException {
            Serdes.Util.deserialize(is, this);
        }

//        /** Signal key on/off */
//		public void keyOnOff(boolean on)

        private static final int[] s_step_scale = {57, 57, 57, 57, 77, 102, 128, 153};

        /**
         * Master clocking function.
         */
        public void clock() {
            // only process if active and not recording (which we don't support)
            if (m_regs.execute() == 0 || m_regs.record() != 0 || (m_status & STATUS_INTERNAL_PLAYING) == 0) {
                m_prev_output = m_output;
                m_position = 0;
                set_reset_status(0, STATUS_INTERNAL_PLAYING);
                return;
            }

            // otherwise, advance the step
            int position = m_position + m_regs.delta_n();
            m_position = position & 0xffff;
            if (position < 0x1_0000)
                return;

            // if we have nibbles available, process them
            if (m_nibbles != 0) {
                // fetch the next nibble
                int data = consume_nibbles(1);

                // forecast to next forecast: 1/8, 3/8, 5/8, 7/8, 9/8, 11/8, 13/8, 15/8
                int delta = (2 * bitfield(data, 0, 3) + 1) * m_adpcm_step / 8;
                if (bitfield(data, 3) != 0)
                    delta = -delta;

                // add and clamp to 16 bits
                m_accumulator = clamp(m_accumulator + delta, -32768, 32767);

                // scale the ADPCM step: 0.9, 0.9, 0.9, 0.9, 1.2, 1.6, 2.0, 2.4
                m_adpcm_step = clamp((m_adpcm_step * s_step_scale[bitfield(data, 0, 3)]) / 64, STEP_MIN, STEP_MAX);

                // make the new output equal to the accumulator
                m_prev_output = m_output;
                m_output = m_accumulator;

                // if we've drained all the nibbles, that means we're at a repeat point or end of sample
                if (m_nibbles == 0) {
                    // reset the ADPCM state (but leave output alone)
                    m_accumulator = 0;
                    m_adpcm_step = STEP_MIN;

                    // always set EOS bit, even if repeating
                    set_reset_status(STATUS_EOS);
                    log_keyon.log(Level.DEBUG, "%s".formatted("ADPCM EOS"));

                    // clear playing flag if we're not repeating
                    if (m_regs.repeat() == 0)
                        set_reset_status(0, STATUS_INTERNAL_PLAYING);
                }
            }

            // if we don't have at least 3 nibbles in the buffer, request more data
            if ((m_status & STATUS_INTERNAL_PLAYING) != 0 && m_nibbles < 3) {
                // if we hit the end address after this fetch, handle looping/ending
                if (request_data()) {
                    // the final 3 samples are not played; chop them from the stream
                    consume_nibbles(3);

                    // this should always end up as 1; the logic above assumes we will hit
                    // 0 nibbles after processing the next one
                    assert m_nibbles == 1;

                    // if repeating, set the current address back to start for next fetch
                    if (m_regs.repeat() != 0)
                        latch_addresses();
                }
            }
        }

        /**
         * Returns the computed output value, with panning applied.
         */
        //template<int NumOutputs>
        public final void output(YmFm.Output output, int rShift) {
            // mask out some channels for debug purposes
            if ((Debug.GLOBAL_ADPCM_B_CHANNEL_MASK & 1) == 0)
                return;

            // do a linear interpolation between samples
            int result = (m_prev_output * ((m_position ^ 0xffff) + 1) + m_output * m_position) >> 16;

            // apply volume (level) in a linear fashion and reduce
            result = (result * m_regs.level()) >> (8 + rShift);

            // apply to left/right
            if (output.getNumOutputs() == 1 || m_regs.pan_left() != 0)
                output.data[0] += result;
            if (output.getNumOutputs() > 1 && m_regs.pan_right() != 0)
                output.data[1] += result;
        }

        /** return the status register */
        public final int status() {
            return m_status & STATUS_EXTERNAL;
        }

        /** clear bits in the status register */
        public final void clear_status(int status) {
            m_status &= ~(status & STATUS_EXTERNAL);
        }

        /**
         * Handles special register reads.
         */
        public int read(int regNum) {
            int result = 0;

            // register 8 reads over the bus under some conditions
            if (regNum == 0x08 && m_regs.execute() == 0 && m_regs.record() == 0 && m_regs.external() != 0)
                result = read_ram();

            return result;
        }

        /**
         * Handles special register writes.
         */
        public void write(int regNum, int value) {
            // register 0 can do a reset; also use writes here to reset the
            // dummy read counter
            if (regNum == 0x00) {
                // reset flag stops playback and holds output, but does not clear the
                // externally-visible playing flag
                if (m_regs.resetflag() != 0)
                    set_reset_status(STATUS_BRDY | (((m_status & STATUS_INTERNAL_PLAYING) != 0) ? STATUS_EOS : 0), STATUS_INTERNAL_PLAYING);

                // all other modes set up for an operation
                else {
                    // initialize the core state; appears to leave EOS flag alone until next execute
                    set_reset_status(STATUS_BRDY, STATUS_PLAYING | STATUS_INTERNAL_DRAIN | STATUS_INTERNAL_PLAYING | STATUS_INTERNAL_SUPPRESS_WRITE);

                    // flag the address to be latched at the next access; this is necessary
                    // because it is allowed to program the start/stop addresses after this
                    // command byte is written
                    m_curAddress = LATCH_ADDRESS;

                    // if playing, set the playing status
                    if (m_regs.execute() != 0) {
                        m_buffer = 0;
                        m_nibbles = 0;
                        m_position = 0;
                        m_accumulator = 0;
                        m_adpcm_step = STEP_MIN;
                        m_output = 0;

                        set_reset_status(STATUS_PLAYING | STATUS_INTERNAL_PLAYING, STATUS_EOS);

                        // don't log masked channels
                        if ((Debug.GLOBAL_ADPCM_B_CHANNEL_MASK & 1) != 0)
                            log_keyon.log(Level.DEBUG, "KeyOn ADPCM-B: rep=%d spk=%d pan=%d%d dac=%d 8b=%d rom=%d ext=%d rec=%d start=%04X end=%04X pre=%04X dn=%04X lvl=%02X lim=%04X".formatted(
                                    m_regs.repeat(),
                                    m_regs.speaker(),
                                    m_regs.pan_left(),
                                    m_regs.pan_right(),
                                    m_regs.dac_enable(),
                                    m_regs.dram_8bit(),
                                    m_regs.rom_ram(),
                                    m_regs.external(),
                                    m_regs.record(),
                                    m_regs.start(),
                                    m_regs.end(),
                                    m_regs.prescale(),
                                    m_regs.delta_n(),
                                    m_regs.level(),
                                    m_regs.limit()));
                    }
                }
            }

            // register 8 writes over the bus under some conditions
            else if (regNum == 0x08) {
                // writing during execute
                if (m_regs.execute() != 0) {
                    // if writing from the CPU during execute, clear the ready flag; data will be picked
                    // up on next fetch
                    if (m_regs.record() == 0 && m_regs.external() == 0)
                        set_reset_status(0, STATUS_BRDY);
                }

                // if writing to external data, process record mode, which writes data to RAM
                else if (m_regs.external() != 0 && m_regs.record() != 0)
                    write_ram(value);

                // writes in external non-record mode appear to behave like a read in that it will advance
                // the address and consume a nibble, but the last written value will still be present
                else
                    read_ram();
            }
        }

        /** update the status register */
        private void set_reset_status(int set) {
            set_reset_status(set, 0);
        }

        /** update the status register */
        private void set_reset_status(int set, int reset) {
            m_status = (m_status & ~reset) | set;
        }

        /**
         * Computes the current address shift amount based on register settings.
         */
        private int address_shift() {
            // if a constant address shift, just provide that
            if (m_address_shift != 0)
                return m_address_shift;

            // if ROM or 8-bit DRAM, shift is 5 bits
            if (m_regs.rom_ram() != 0)
                return 5;
            if (m_regs.dram_8bit() != 0)
                return 5;

            // otherwise, shift is 2 bits
            return 2;
        }

        /**
         * Advances the address, checking for end/limit values at programmed boundaries;
         * returns true if the end is hit.
         */
        private boolean advance_address() {
            // if we're fetching the last byte of a unit, check ending conditions
            int shift = address_shift();
            int mask = (1 << shift) - 1;

            // should never get here with an uninitialized current address
            assert m_curAddress != LATCH_ADDRESS;

            // if at the end of a unit, check for end/limit
            if ((m_curAddress & mask) == mask) {
                // shift off the low address bits and check against the end
                int unitaddr = m_curAddress >>> shift;
                if (unitaddr == m_regs.end())
                    return true;

                // wrap at the limit address; this does not report any status
                else if (unitaddr == m_regs.limit()) {
                    m_curAddress = 0;
                    return false;
                }
            }

            // advance the address
            m_curAddress = (m_curAddress + 1) & 0xff_ffff;
            return false;
        }

        /**
         * Requests another byte of data for the buffer; used by both playback and
         * data reading code.
         */
        private boolean request_data() {
            // pick up the current address if this is the first read
            if (m_curAddress == LATCH_ADDRESS)
                latch_addresses();

            // if CPU-driven, just set the flag and return true
            if (m_regs.external() == 0) {
                // if data was written, consume it
                if ((m_status & STATUS_BRDY) == 0)
                    append_buffer_byte(m_regs.cpudata());
                set_reset_status(STATUS_BRDY);
                return false;
            }

            // append the new byte to our buffer; also write to the cpudata register to match
            // behavior of dummy reads from real chip
            int data = m_owner.intf().ymfm_external_read(ADPCM_B, m_curAddress);
            append_buffer_byte(data);
            m_regs.write(0x08, data);

            // advance the address, returning true if we hit the end
            return advance_address();
        }

        /**
         * Performs a read cycle from RAM/ROM.
         */
        private int read_ram() {
            // if this is the first read, ensure there is at least 2 bytes of data available,
            // padding with the cpudata register if needed
            if (m_curAddress == LATCH_ADDRESS) {
                set_reset_status(0, STATUS_INTERNAL_DRAIN);
                while (m_nibbles < 4)
                    append_buffer_byte(m_regs.cpudata());
            }

            // if we have the nibbles, return them
            int result = consume_nibbles(2);
            set_reset_status(STATUS_BRDY);

            // if we previously hit the end and we're draining, see if we're out
            if ((m_status & STATUS_INTERNAL_DRAIN) != 0) {
                // if we run out of nibbles, mark end of sample and reset the address
                if (m_nibbles == 0) {
                    set_reset_status(STATUS_EOS, STATUS_INTERNAL_DRAIN);

                    // if repeating, add one dummy sample and issue a fetch of the first byte
                    if (m_regs.repeat() != 0) {
                        append_buffer_byte(m_regs.cpudata());
                        m_curAddress = m_regs.start() << address_shift();
                        request_data();
                    }

                    // otherwise, reset the address
                    else
                        m_curAddress = LATCH_ADDRESS;
                }
            }

            // if not draining, then request more data and start draining if we hit the end
            else if (request_data())
                set_reset_status(STATUS_INTERNAL_DRAIN);

            return result;
        }

        /**
         * Performs a write cycle to RAM.
         */
        private void write_ram(int value) {
            // normal write case, unsuppressed
            if ((m_status & STATUS_INTERNAL_SUPPRESS_WRITE) == 0) {
                // latch the current address if this is the first write
                if (m_curAddress == LATCH_ADDRESS)
                    latch_addresses();

                // write the data
                m_owner.intf().ymfm_external_write(ADPCM_B, m_curAddress, value);
                set_reset_status(STATUS_BRDY);

                // advance; if we hit the end, signal EOS and put ourselves back in the latching state
                if (advance_address()) {
                    set_reset_status(STATUS_EOS);
                    m_curAddress = LATCH_ADDRESS;

                    // in the repeat case, suppress further writes
                    if (m_regs.repeat() != 0)
                        set_reset_status(STATUS_INTERNAL_SUPPRESS_WRITE);
                }
            }

            // suppressed writes after reaching stop address in repeat mode; note that this runs
            // immediately after the EOS condition above, as well as on subsequent writes
            if ((m_status & STATUS_INTERNAL_SUPPRESS_WRITE) != 0) {
                // reset the buffer to 4 nibbles with 0 and the value written, then trigger a read
                // cycle which will consume the 0 and clock in the next byte, leaving the value
                // written as the next byte to consume
                m_buffer = (value & 0xff) << 16;
                m_nibbles = 4;
                read_ram();
            }
        }

        /** latch the current address */
        private void latch_addresses() {
            m_curAddress = m_regs.external() != 0 ? (m_regs.start() << address_shift()) : 0;
        }

        /** append a byte to our internal buffer */
        private void append_buffer_byte(int data) {
            m_buffer |= (data & 0xff) << (24 - 4 * m_nibbles);
            m_nibbles += 2;
        }

        /** consume the requested number of nibbles from the buffer */
        private int consume_nibbles(int count) {
            int result = m_buffer >>> (32 - 4 * count);
            m_buffer <<= 4 * count;
            m_nibbles = (m_nibbles > count) ? (m_nibbles - count) : 0;
            return result;
        }

        // internal state

        /** address bits shift-left */
        private final int m_address_shift;
        /** currently playing? */
        @Element(sequence = 1)
        private int m_status;
        /** buffer of bytes read, left-justified */
        @Element(sequence = 2)
        private int m_buffer;
        /** number of nibbles in m_bytebuffer */
        @Element(sequence = 3)
        private int m_nibbles;
        /** current fractional position */
        @Element(sequence = 4)
        private int m_position;
        /** current address */
        @Element(sequence = 5)
        private int m_curAddress;
        /** accumulator */
        @Element(sequence = 6)
        private int m_accumulator;
        /** current output value */
        @Element(sequence = 7)
        private int m_output;
        /** previous output value (for linear interp) */
        @Element(sequence = 8)
        private int m_prev_output;
        /** next forecast */
        @Element(sequence = 9)
        private int m_adpcm_step;
        /** reference to registers */
        private final Adpcm.RegistersB m_regs;
        /** reference to our owner */
        private final Adpcm.EngineB m_owner;
    }

    //
    // ADPCM "B" ENGINE
    //

    /** EngineB */
    protected static class EngineB {

        /**
         * Constructor.
         */
        public EngineB(YmFm.Interface intf, int addrShift /* = 0 */) {
            m_intf = intf;

            // create the channel (only one supported for now, but leaving possibilities open)
            m_channel = new Adpcm.ChannelB(this, addrShift);
        }

        /**
         * Resets the engine state.
         */
        public void reset() {
            // reset registers
            m_regs.reset();

            // reset each channel
            m_channel.reset();
        }

        /**
         * Saves the data.
         */
        public void save(OutputStream os) throws IOException {
            // save our state
            m_regs.save(os);

            // save channel state
            m_channel.save(os);
        }

        /**
         * Restores the data.
         */
        public void restore(InputStream is) throws IOException {
            // save our state
            m_regs.restore(is);

            // save channel state
            m_channel.restore(is);
        }

        /**
         * Master clocking function.
         */
        public void clock() {
            // clock each channel, setting a bit in result if it finished
            m_channel.clock();
        }

        /**
         * Master output function.
         */
        //template<int NumOutputs>
        public void output(YmFm.Output output, int rShift) {
            // compute the output of each channel
            m_channel.output(output, rShift);
        }

        //template void EngineB.output<1>(Output<1> output, int rShift);
        //template void EngineB.output<2>(Output<2> output, int rShift);

        /** read from the ADPCM-B registers */
        public int read(int regNum) {
            return m_channel.read(regNum);
        }

        /**
         * Handles writes to the ADPCM-B registers.
         */
        public void write(int regNum, int data) {
            // store the raw value to the register array;
            // most writes are passive, consumed only when needed
            m_regs.write(regNum, data);

            // let the channel handle any special writes
            m_channel.write(regNum, data);
        }

        /** status */
        public final int status() {
            return m_channel.status();
        }

        public final void clear_status(int status) {
            m_channel.clear_status(status);
        }

        /** Returns a reference to our interface */
        public YmFm.Interface intf() {
            return m_intf;
        }

        /** Returns a reference to our registers */
        public Adpcm.RegistersB regs() {
            return m_regs;
        }

        // internal state

        /** reference to our interface */
        private final YmFm.Interface m_intf;
        /** channel pointer */
        private final Adpcm.ChannelB m_channel;
        /** registers */
        private final Adpcm.RegistersB m_regs = new Adpcm.RegistersB();
    }
}
