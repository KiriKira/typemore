import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.*;
import ghidra.program.model.mem.*;
import ghidra.program.model.listing.*;
import ghidra.program.model.symbol.*;
import java.util.*;

// DumpVtable.java <mangled RTTI name> ... : locate typeinfo for the RTTI name, then its vtable, print slots.
public class DumpVtable extends GhidraScript {
    public void run() throws Exception {
        Memory mem = currentProgram.getMemory();
        for (String name : getScriptArgs()) {
            byte[] pat = name.getBytes("UTF-8");
            List<Address> found = new ArrayList<>();
            Address a = mem.findBytes(mem.getMinAddress(), mem.getMaxAddress(), pat, null, true, monitor);
            while (a != null) {
                found.add(a);
                Address next = a.next();
                if (next == null) break;
                a = mem.findBytes(next, mem.getMaxAddress(), pat, null, true, monitor);
                if (found.size() > 4) break;
            }
            println("=== RTTI " + name + " : " + found.size() + " occ");
            for (Address s : found) {
                println("  name str at " + s);
                for (Reference r : currentProgram.getReferenceManager().getReferencesTo(s)) {
                    Address from = r.getFromAddress();
                    long typeinfo = from.getOffset() - 4;
                    println("    typeinfo maybe 0x" + Long.toHexString(typeinfo) + " (ref from " + from + ")");
                    // vtable points to typeinfo at vtable+4
                    for (Reference r2 : currentProgram.getReferenceManager().getReferencesTo(toAddr(typeinfo))) {
                        long vt = r2.getFromAddress().getOffset() - 4;
                        println("      vtable maybe 0x" + Long.toHexString(vt) + " (typeinfo ref from " + r2.getFromAddress() + ")");
                        for (int i = 0; i < 28; i++) {
                            try {
                                int p = mem.getInt(toAddr(vt + i * 4));
                                Function f = getFunctionContaining(toAddr(p & 0xffffffffL));
                                println("        [" + i + "] 0x" + Integer.toHexString(p)
                                    + (f == null ? "" : "  " + f.getEntryPoint() + " " + f.getName()));
                            } catch (Exception e) {
                                println("        [" + i + "] read fail");
                                break;
                            }
                        }
                    }
                }
            }
        }
    }
}
