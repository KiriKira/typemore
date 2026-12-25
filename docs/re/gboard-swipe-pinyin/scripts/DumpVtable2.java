import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.*;
import ghidra.program.model.mem.*;
import ghidra.program.model.listing.*;
import java.util.*;

// DumpVtable2.java <typeinfo hexaddr> ... : scan memory for a 4-byte pointer to typeinfo (vtable slot 1),
// then dump the following function-pointer slots.
public class DumpVtable2 extends GhidraScript {
    public void run() throws Exception {
        Memory mem = currentProgram.getMemory();
        for (String s : getScriptArgs()) {
            long ti = Long.parseLong(s, 16);
            byte[] pat = new byte[] { (byte) (ti & 0xff), (byte) ((ti >> 8) & 0xff), (byte) ((ti >> 16) & 0xff), (byte) ((ti >> 24) & 0xff) };
            Address a = mem.findBytes(mem.getMinAddress(), mem.getMaxAddress(), pat, null, true, monitor);
            int n = 0;
            println("=== typeinfo 0x" + Long.toHexString(ti));
            while (a != null && n < 6) {
                long o = a.getOffset();
                println("  typeinfo slot at 0x" + Long.toHexString(o) + "  => vtable head 0x" + Long.toHexString(o - 4));
                for (int i = 0; i < 28; i++) {
                    try {
                        int p = mem.getInt(toAddr(o + 4 + i * 4L));
                        if (p == 0) { println("    [" + i + "] 0x0"); continue; }
                        Function f = getFunctionContaining(toAddr(p & 0xffffffffL));
                        println("    [" + i + "] 0x" + Integer.toHexString(p) + (f == null ? "" : "  " + f.getEntryPoint() + " " + f.getName()));
                    } catch (Exception e) {
                        println("    [" + i + "] read fail");
                        break;
                    }
                }
                n++;
                Address next = a.next();
                if (next == null) break;
                a = mem.findBytes(next, mem.getMaxAddress(), pat, null, true, monitor);
            }
        }
    }
}
