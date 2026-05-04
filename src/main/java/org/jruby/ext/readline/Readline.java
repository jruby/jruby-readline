/***** BEGIN LICENSE BLOCK *****
 * Version: EPL 1.0/GPL 2.0/LGPL 2.1
 *
 * The contents of this file are subject to the Eclipse Public
 * License Version 1.0 (the "License"); you may not use this file
 * except in compliance with the License. You may obtain a copy of
 * the License at http://www.eclipse.org/legal/epl-v10.html
 *
 * Software distributed under the License is distributed on an "AS
 * IS" basis, WITHOUT WARRANTY OF ANY KIND, either express or
 * implied. See the License for the specific language governing
 * rights and limitations under the License.
 *
 * Copyright (C) 2006 Ola Bini <ola@ologix.com>
 * Copyright (C) 2006 Damian Steer <pldms@mac.com>
 * Copyright (C) 2008 Joseph LaFata <joe@quibb.org>
 * 
 * Alternatively, the contents of this file may be used under the terms of
 * either of the GNU General Public License Version 2 or later (the "GPL"),
 * or the GNU Lesser General Public License Version 2.1 or later (the "LGPL"),
 * in which case the provisions of the GPL or the LGPL are applicable instead
 * of those above. If you wish to allow use of your version of this file only
 * under the terms of either the GPL or the LGPL, and not to allow others to
 * use your version of this file under the terms of the EPL, indicate your
 * decision by deleting the provisions above and replace them with the notice
 * and other provisions required by the GPL or the LGPL. If you do not delete
 * the provisions above, a recipient may use your version of this file under
 * the terms of any one of the EPL, the GPL or the LGPL.
 ***** END LICENSE BLOCK *****/
package org.jruby.ext.readline;

import java.io.IOException;
import java.nio.CharBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.jline.reader.Candidate;
import org.jline.reader.Completer;
import org.jline.reader.History;
import org.jline.reader.LineReader;
import org.jline.reader.LineReaderBuilder;
import org.jline.reader.ParsedLine;
import org.jline.reader.Widget;
import org.jline.reader.impl.DefaultParser;
import org.jline.reader.impl.LineReaderImpl;
import org.jline.reader.impl.completer.StringsCompleter;
import org.jline.reader.impl.history.DefaultHistory;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;

import org.jruby.*;
import org.jruby.anno.JRubyMethod;
import org.jruby.anno.JRubyModule;
import org.jruby.exceptions.RaiseException;
import org.jruby.runtime.*;
import org.jruby.runtime.builtin.IRubyObject;
import org.jruby.util.ByteList;
import org.jruby.util.log.Logger;
import org.jruby.util.log.LoggerFactory;

import static org.jruby.runtime.Visibility.*;

/**
 * @author <a href="mailto:ola.bini@ki.se">Ola Bini</a>
 * @author <a href="mailto:pldms@mac.com">Damian Steer</a>
 * @author <a href="mailto:koichiro@meadowy.org">Koichiro Ohba</a>
 */
@JRubyModule(name = "Readline")
public class Readline {

    private final static boolean DEBUG = false;

    private static final Logger LOG = LoggerFactory.getLogger(Readline.class);

    static {
        if (DEBUG) {
            LOG.setDebugEnable(true);

            try {
                if (System.getProperty("jline.internal.Log.debug") == null) {
                    System.setProperty("jline.internal.Log.debug", "true");
                }
            } catch (SecurityException ex) { /* ignored */ }
        }
    }

    public static final char ESC_KEY_CODE = (char) 27;
    public static class ConsoleHolder {
        public LineReader readline;
        transient volatile Completer currentCompletor;
        public final DefaultHistory history = new DefaultHistory();
    }

    public static void load(Ruby runtime) {
        createReadline(runtime);
    }

    public static void createReadline(final Ruby runtime) {
        final ConsoleHolder holder = new ConsoleHolder();

        RubyModule mReadline = runtime.defineModule("Readline");

        mReadline.dataWrapStruct(holder);

        mReadline.defineAnnotatedMethods(Readline.class);
        mReadline.setConstant("COMPLETION_CASE_FOLD", runtime.getNil(), true); // private_constant

        IRubyObject hist = runtime.getObject().callMethod(runtime.getCurrentContext(), "new");
        mReadline.setConstant("HISTORY", hist);
        hist.getSingletonClass().includeModule(runtime.getEnumerable());
        hist.getSingletonClass().defineAnnotatedMethods(HistoryMethods.class);

        // MRI does similar thing on MacOS X with 'EditLine wrapper'.
        mReadline.setConstant("VERSION", runtime.newString("JLine wrapper"));
    }

    // We lazily initialize this in case Readline.readline has been overridden in ruby (s_readline)
    protected static void initReadline(final Ruby runtime, final ConsoleHolder holder) {
        final LineReader readline;
        try {
            final Terminal terminal = TerminalBuilder.builder().build();
            LineReaderBuilder builder = LineReaderBuilder.builder()
                    .terminal(terminal)
                    .history(holder.history)
                    .variable(LineReader.HISTORY_FILE, null); // keep history in-memory only, matching JLine 2 MemoryHistory behavior
            if (holder.currentCompletor != null) {
                builder.completer(holder.currentCompletor);
            }
            readline = holder.readline = builder.build();
        } catch (IOException ioe) {
            throw runtime.newIOErrorFromException(ioe);
        }

        if (holder.currentCompletor == null) {
            holder.currentCompletor = new StringsCompleter(new Candidate[0]);
            ((LineReaderImpl) readline).setCompleter(holder.currentCompletor);
        }

        // JRUBY-852: ignore ESC key so it doesn't cause IRB to quit
        readline.getKeyMaps().get(LineReader.MAIN).bind(
                (Widget) () -> { readline.callWidget(LineReader.BEEP); return true; }, "");

        RubyModule Readline = runtime.getModule("Readline");
        BlockCallback callback = new BlockCallback() {
            public IRubyObject call(ThreadContext context, IRubyObject[] iRubyObjects, Block block) {
                LOG.debug("finalizing readline (console) backend");

                try {
                    holder.readline.getTerminal().close();
                } catch (Exception ex) {
                    LOG.debug("failed to close console reader:", ex);
                }

                return context.nil;
            }
        };
        Block block = CallBlock.newCallClosure(Readline, Readline, Signature.NO_ARGUMENTS, callback, runtime.getCurrentContext());
        Readline.addFinalizer(RubyProc.newProc(runtime, block, block.type));
    }

    public static History getHistory(ConsoleHolder holder) {
        return holder.history;
    }

    public static ConsoleHolder getHolder(Ruby runtime) {
        return (ConsoleHolder) (runtime.getModule("Readline").dataGetStruct());
    }

    public static ConsoleHolder getHolderWithReadline(Ruby runtime) {
        ConsoleHolder holder = getHolder(runtime);
        if (holder.readline == null) {
            initReadline(runtime, holder);
        }
        return holder;
    }

    public static void setCompletor(ConsoleHolder holder, Completer completor) {
        holder.currentCompletor = completor;
        if (holder.readline != null) {
            ((LineReaderImpl) holder.readline).setCompleter(completor);
        }
    }

    public static Completer getCompletor(ConsoleHolder holder) {
        return holder.currentCompletor;
    }

    @JRubyMethod(name = "readline", module = true, visibility = PRIVATE)
    public static IRubyObject readline(ThreadContext context, IRubyObject recv) {
        return readlineImpl(context, "", false);
    }

    @JRubyMethod(name = "readline", module = true, visibility = PRIVATE)
    public static IRubyObject readline(ThreadContext context, IRubyObject recv, IRubyObject prompt) {
        return readlineImpl(context, prompt.toString(), false);
    }

    @JRubyMethod(name = "readline", module = true, visibility = PRIVATE)
    public static IRubyObject readline(ThreadContext context, IRubyObject recv, IRubyObject prompt, IRubyObject addHistory) {
        return readlineImpl(context, prompt.toString(), addHistory.isTrue());
    }

    private static IRubyObject readlineImpl(ThreadContext context, String prompt, final boolean addHistory) {
        final Ruby runtime = context.runtime;
        ConsoleHolder holder = getHolderWithReadline(runtime);

        String line;
        try {
            line = holder.readline.readLine(prompt);
        } catch (org.jline.reader.UserInterruptException e) {
            // When the user hits CTRL-C, we get a UserInterruptException.
            // We need to convert this to a Ruby Interrupt exception.
            throw new RaiseException(runtime, runtime.getInterrupt(), "Interrupt", true);
        } catch (org.jline.reader.EndOfFileException e) {
            return context.nil;
        }

        if (line == null) return context.nil;

        if (addHistory) holder.readline.getHistory().add(line);

        // Enebo: This is a little weird and a little broken.  We just ask
        // for the bytes and hope they match default_external.  This will
        // work for common cases, but not ones in which the user explicitly
        // sets the default_external to something else.  The second problem
        // is that no al M17n encodings are valid encodings in java.lang.String.
        // We clearly need a byte[]-version of JLine since we cannot totally
        // behave properly using Java Strings.
        ByteList bytes = new ByteList(line.getBytes(), runtime.getDefaultExternalEncoding());
        return RubyString.newString(runtime, bytes);
    }

    @JRubyMethod(name = "input=", module = true, visibility = PRIVATE)
    public static IRubyObject setInput(ThreadContext context, IRubyObject recv, IRubyObject input) {
        // FIXME: JRUBY-3604
        return context.runtime.getNil();
    }

    @JRubyMethod(name = "output=", module = true, visibility = PRIVATE)
    public static IRubyObject setOutput(ThreadContext context, IRubyObject recv, IRubyObject output) {
        // FIXME: JRUBY-3604
        return context.runtime.getNil();
    }

    @JRubyMethod(name = "basic_word_break_characters=", module = true, visibility = PRIVATE)
    public static IRubyObject s_set_basic_word_break_character(IRubyObject recv, IRubyObject achar) {
        Ruby runtime = recv.getRuntime();
        if (!achar.respondsTo("to_str")) {
            throw runtime.newTypeError("can't convert " + achar.getMetaClass() + " into String");
        }
        ProcCompleter.setDelimiter(achar.convertToString().toString());
        return achar;
    }

    @JRubyMethod(name = "basic_word_break_characters", module = true, visibility = PRIVATE)
    public static IRubyObject s_get_basic_word_break_character(IRubyObject recv) {
        return recv.getRuntime().newString(ProcCompleter.getDelimiter());
    }

    @JRubyMethod(name = "completion_proc", module = true, visibility = PRIVATE)
    public static IRubyObject s_get_completion_proc(IRubyObject recv) {
        Completer completer = getCompletor(getHolder(recv.getRuntime()));
        if (completer instanceof ProcCompleter) {
            return ((ProcCompleter) completer).proc;
        }
        return recv.getRuntime().getNil();
    }

    @JRubyMethod(name = "completion_proc=", module = true, visibility = PRIVATE)
    public static IRubyObject s_set_completion_proc(IRubyObject recv, IRubyObject proc) {
        if (!proc.respondsTo("call")) {
            throw recv.getRuntime().newArgumentError("argument must respond to call");
        }
        setCompletor(getHolder(recv.getRuntime()), new ProcCompleter(proc));
        return recv.getRuntime().getNil();
    }

    @JRubyMethod(name = "get_screen_size", module = true, visibility = PRIVATE)
    public static IRubyObject s_get_screen_size(ThreadContext context, IRubyObject recv) {
        Ruby runtime = context.runtime;
        ConsoleHolder holder = getHolderWithReadline(runtime);
        IRubyObject[] ary = new IRubyObject[2];
        ary[0] = runtime.newFixnum(holder.readline.getTerminal().getHeight());
        ary[1] = runtime.newFixnum(holder.readline.getTerminal().getWidth());
        return RubyArray.newArray(runtime, ary);
    }

    @JRubyMethod(name = "set_screen_size", module = true, visibility = PRIVATE)
    public static IRubyObject s_set_screen_size(ThreadContext context, IRubyObject recv, IRubyObject height, IRubyObject width) {
        final int h = height.convertToInteger().getIntValue();
        final int w = width.convertToInteger().getIntValue();
        ConsoleHolder holder = getHolderWithReadline(context.runtime);
        // NOTE: we could do a :
        // ((UnixTerminal) holder.readline.getTerminal()).getSettings().set(...);
        // ... (on *nix) - MRI seems to be silent on set_screen_size (on Linux)
        return recv;
    }

    @JRubyMethod(name = "line_buffer", module = true, visibility = PRIVATE)
    public static IRubyObject s_get_line_buffer(ThreadContext context, IRubyObject recv) {
        Ruby runtime = context.runtime;
        ConsoleHolder holder = getHolderWithReadline(runtime);
        return newString(runtime, holder.readline.getBuffer().toString());
    }

    @JRubyMethod(name = "point", module = true, visibility = PRIVATE)
    public static IRubyObject s_get_point(ThreadContext context, IRubyObject recv) {
        Ruby runtime = context.runtime;
        ConsoleHolder holder = getHolderWithReadline(runtime);
        return runtime.newFixnum(holder.readline.getBuffer().cursor());
    }

    @JRubyMethod(name = "refresh_line", module = true, visibility = PRIVATE)
    public static IRubyObject s_refresh_line(ThreadContext context, IRubyObject recv) {
        Ruby runtime = context.runtime;
        ConsoleHolder holder = getHolderWithReadline(runtime);
        ((org.jline.reader.impl.LineReaderImpl) holder.readline).redisplay();
        return context.nil;
    }

    @JRubyMethod(name = "basic_quote_characters", module = true)
    public static IRubyObject basic_quote_characters(ThreadContext context, IRubyObject recv) {
        return context.nil; // NOT IMPLEMENTED
    }

    @JRubyMethod(name = "basic_quote_characters=", module = true)
    public static IRubyObject set_basic_quote_characters(ThreadContext context, IRubyObject recv, IRubyObject chars) {
        warn(context, recv, "Readline.basic_quote_characters= not implemented");
        return context.nil; // NOT IMPLEMENTED
    }

    @JRubyMethod(name = "filename_quote_characters", module = true)
    public static IRubyObject filename_quote_characters(ThreadContext context, IRubyObject recv) {
        return context.nil; // NOT IMPLEMENTED
    }

    @JRubyMethod(name = "filename_quote_characters=", module = true)
    public static IRubyObject set_filename_quote_characters(ThreadContext context, IRubyObject recv, IRubyObject chars) {
        warn(context, recv, "Readline.filename_quote_characters= not implemented");
        return context.nil; // NOT IMPLEMENTED
    }

    @JRubyMethod(name = "completer_quote_characters", module = true)
    public static IRubyObject completer_quote_characters(ThreadContext context, IRubyObject recv) {
        return context.nil; // NOT IMPLEMENTED
    }

    @JRubyMethod(name = "completer_quote_characters=", module = true)
    public static IRubyObject set_completer_quote_characters(ThreadContext context, IRubyObject recv, IRubyObject chars) {
        warn(context, recv, "Readline.completer_quote_characters= not implemented");
        return context.nil; // NOT IMPLEMENTED
    }

    @JRubyMethod(name = "completer_word_break_characters", module = true)
    public static IRubyObject completer_word_break_characters(ThreadContext context, IRubyObject recv) {
        return context.nil; // NOT IMPLEMENTED
    }

    @JRubyMethod(name = "completer_word_break_characters=", module = true)
    public static IRubyObject set_completer_word_break_characters(ThreadContext context, IRubyObject recv, IRubyObject chars) {
        warn(context, recv, "Readline.completer_word_break_characters= not implemented");
        return context.nil; // NOT IMPLEMENTED
    }

    @JRubyMethod(name = "completion_append_character", module = true)
    public static IRubyObject completion_append_character(ThreadContext context, IRubyObject recv) {
        return context.nil;
    }

    @JRubyMethod(name = "completion_append_character=", module = true)
    public static IRubyObject set_completion_append_character(ThreadContext context, IRubyObject recv, IRubyObject achar) {
        warn(context, recv, "Readline.completion_append_character= not supported by JLine 3");
        return context.nil;
    }

    @JRubyMethod(name = "completion_case_fold", module = true)
    public static IRubyObject completion_case_fold(ThreadContext context, IRubyObject recv) {
        return context.runtime.getModule("Readline").getConstant("COMPLETION_CASE_FOLD");
    }

    @JRubyMethod(name = "completion_case_fold=", module = true)
    public static IRubyObject set_completion_case_fold(ThreadContext context, IRubyObject recv, IRubyObject fold) {
        context.runtime.getModule("Readline").setConstant("COMPLETION_CASE_FOLD", fold, true);
        // FIXME: NOT IMPLEMENTED - this is really a noop
        return fold;
    }

    @JRubyMethod(name = { "emacs_editing_mode", "emacs_editing_mode?" }, module = true)
    public static IRubyObject emacs_editing_mode(ThreadContext context, IRubyObject recv) {
        return context.nil; // NOT IMPLEMENTED
    }

    @JRubyMethod(name = { "vi_editing_mode", "vi_editing_mode?" }, module = true)
    public static IRubyObject vi_editing_mode(ThreadContext context, IRubyObject recv) {
        return context.nil; // NOT IMPLEMENTED
    }

    // JLine 3's DefaultHistory has no remove(int) or set(int, String).
    // We implement them by rebuilding the history list via purge() + re-add.
    private static void removeAt(Ruby runtime, ConsoleHolder holder, int index) {
        List<String> entries = new ArrayList<String>();
        for (History.Entry e : holder.history) entries.add(e.line());
        entries.remove(index);
        try { holder.history.purge(); } catch (IOException e) { throw runtime.newIOErrorFromException(e); }
        for (String line : entries) holder.history.add(line);
    }

    private static void setAt(Ruby runtime, ConsoleHolder holder, int index, String value) {
        List<String> entries = new ArrayList<String>();
        for (History.Entry e : holder.history) entries.add(e.line());
        entries.set(index, value);
        try { holder.history.purge(); } catch (IOException e) { throw runtime.newIOErrorFromException(e); }
        for (String line : entries) holder.history.add(line);
    }

    public static class HistoryMethods {
        @JRubyMethod(name = {"push", "<<"}, rest = true)
        public static IRubyObject s_push(IRubyObject recv, IRubyObject[] lines) {
            ConsoleHolder holder = getHolder(recv.getRuntime());
            for (int i = 0; i < lines.length; i++) {
                RubyString line = lines[i].convertToString();
                holder.history.add(line.getUnicodeValue());
            }
            return recv;
        }

        @JRubyMethod(name = "pop")
        public static IRubyObject s_pop(IRubyObject recv) {
            Ruby runtime = recv.getRuntime();
            ConsoleHolder holder = getHolder(runtime);

            if (holder.history.isEmpty()) return runtime.getNil();

            int last = holder.history.last();
            String line = holder.history.get(last);
            removeAt(runtime, holder, last);
            return newString(runtime, line);
        }

        @JRubyMethod(name = "to_a")
        public static IRubyObject s_hist_to_a(IRubyObject recv) {
            Ruby runtime = recv.getRuntime();
            ConsoleHolder holder = getHolder(runtime);
            RubyArray histList = runtime.newArray(holder.history.size());

            for (History.Entry entry : holder.history) {
                histList.append(newString(runtime, entry.line()));
            }

            return histList;
        }

        @JRubyMethod(name = "to_s")
        public static IRubyObject s_hist_to_s(IRubyObject recv) {
            return recv.getRuntime().newString("HISTORY");
        }

        @JRubyMethod(name = "[]")
        public static IRubyObject s_hist_get(IRubyObject recv, IRubyObject index) {
            Ruby runtime = recv.getRuntime();
            ConsoleHolder holder = getHolder(runtime);
            int i = index.convertToInteger().getIntValue();

            if (i < 0) i += holder.history.size();

            try {
                return newString(runtime, holder.history.get(i));
            } catch (IndexOutOfBoundsException ioobe) {
                throw runtime.newIndexError("invalid history index: " + i);
            }
        }

        @JRubyMethod(name = "[]=")
        public static IRubyObject s_hist_set(IRubyObject recv, IRubyObject index, IRubyObject val) {
            Ruby runtime = recv.getRuntime();
            ConsoleHolder holder = getHolder(runtime);
            int i = index.convertToInteger().getIntValue();

            if (i < 0) i += holder.history.size();

            if (i < 0 || i >= holder.history.size()) {
                throw runtime.newIndexError("invalid history index: " + i);
            }
            setAt(runtime, holder, i, val.asJavaString());
            return runtime.getNil();
        }

        @JRubyMethod(name = "shift")
        public static IRubyObject s_hist_shift(IRubyObject recv) {
            Ruby runtime = recv.getRuntime();
            ConsoleHolder holder = getHolder(runtime);

            if (holder.history.isEmpty()) return runtime.getNil();

            try {
                int first = holder.history.first();
                String line = holder.history.get(first);
                removeAt(runtime, holder, first);
                return newString(runtime, line);
            } catch (IndexOutOfBoundsException ioobe) {
                throw runtime.newIndexError("history shift error");
            }
        }

        @JRubyMethod(name = {"length", "size"})
        public static IRubyObject s_hist_length(IRubyObject recv) {
            Ruby runtime = recv.getRuntime();
            ConsoleHolder holder = getHolder(runtime);

            return runtime.newFixnum(holder.history.size());
        }

        @JRubyMethod(name = "empty?")
        public static IRubyObject s_hist_empty_p(IRubyObject recv) {
            Ruby runtime = recv.getRuntime();
            ConsoleHolder holder = getHolder(runtime);

            return runtime.newBoolean(holder.history.isEmpty());
        }

        @JRubyMethod(name = "delete_at")
        public static IRubyObject s_hist_delete_at(IRubyObject recv, IRubyObject index) {
            Ruby runtime = recv.getRuntime();

            ConsoleHolder holder = getHolder(runtime);
            int i = RubyNumeric.num2int(index);

            if (i < 0) i += holder.history.size();

            try {
                String line = holder.history.get(i);
                removeAt(runtime, holder, i);
                return newString(runtime, line);
            } catch (IndexOutOfBoundsException ioobe) {
                throw runtime.newIndexError("invalid history index: " + i);
            }
        }

        @JRubyMethod(name = "each")
        public static IRubyObject each(ThreadContext context, IRubyObject recv, Block block) {
            ConsoleHolder holder = getHolder(context.runtime);

            for (History.Entry entry : holder.history) {
                block.yield(context, newString(context.runtime, entry.line()));
            }
            return recv;
        }

        @JRubyMethod(name = "clear")
        public static IRubyObject clear(ThreadContext context, IRubyObject recv, Block block) {
            ConsoleHolder holder = getHolder(context.runtime);

            try {
                holder.history.purge();
            } catch (IOException e) {
                throw new RaiseException(context.runtime, context.runtime.getIOError(), e.getMessage(), true);
            }

            return context.nil;
        }

        @Deprecated
        public static IRubyObject s_hist_each(IRubyObject recv, Block block) {
            return each(recv.getRuntime().getCurrentContext(), recv, block);
        }

    }

    private static RubyString newString(final Ruby runtime, CharSequence str) {
        if (str instanceof RubyString) return (RubyString) str;

        RubyString s = RubyString.newString(runtime, str);
        s.setTaint(true);
        return s;
    }

    private static void warn(ThreadContext context, final IRubyObject recv, CharSequence str) {
        recv.callMethod(context, "warn", RubyString.newString(context.runtime, str));
    }

    // Complete using a Proc object
    public static class ProcCompleter implements Completer {

        final IRubyObject proc;
        //\t\n\"\'`@$><=;|&{
        static String[] delimiters = {" ", "\t", "\n", "\"", "\\", "'", "`", "@", "$", ">", "<", "=", ";", "|", "&", "{", "("};

        public ProcCompleter(IRubyObject proc) { this.proc = proc; }

        public static String getDelimiter() {
            StringBuilder str = new StringBuilder(delimiters.length);
            for (String delimiter : delimiters) {
                str.append(delimiter);
            }
            return str.toString();
        }

        public static void setDelimiter(String delimiter) {
            List<String> list = new ArrayList<String>();
            CharBuffer buf = CharBuffer.wrap(delimiter);
            while (buf.hasRemaining()) {
                list.add(String.valueOf(buf.get()));
            }
            delimiters = list.toArray(new String[list.size()]);
        }

        private int wordIndexOf(String buffer) {
            int index = 0;
            for (String c : delimiters) {
                index = buffer.lastIndexOf(c);
                if (index != -1) return index;
            }
            return index;
        }

        @Override
        public void complete(LineReader reader, ParsedLine line, List<Candidate> candidates) {
            String buffer = line.line().substring(0, line.cursor());
            int index = wordIndexOf(buffer);
            if (index != -1) buffer = buffer.substring(index + 1);

            Ruby runtime = proc.getRuntime();
            ThreadContext context = runtime.getCurrentContext();
            IRubyObject result = proc.callMethod(context, "call", runtime.newString(buffer));
            if (!(result instanceof RubyArray)) {
                result = result.callMethod(context, "to_a");
            }
            
            if (result instanceof List) {
                List<Object> list = (List) result;
                for (int i=0; i<list.size(); i++) {
                    Object obj = list.get(i);
                    if (obj != null) candidates.add(new Candidate(obj.toString()));
                }
                Collections.sort(candidates);
            }
        }
    }

    // Fix FileNameCompletor to work mid-line
    public static class RubyFileNameCompletor extends org.jline.reader.impl.completer.FileNameCompleter {
        @Override
        public void complete(LineReader reader, ParsedLine line, List<Candidate> candidates) {
            String buffer = line.line().substring(0, line.cursor());
            int index = buffer.lastIndexOf(' ');
            if (index != -1) {
                buffer = buffer.substring(index + 1);
            }
            super.complete(reader, new DefaultParser().parse(buffer, buffer.length()), candidates);
        }
    }
}
