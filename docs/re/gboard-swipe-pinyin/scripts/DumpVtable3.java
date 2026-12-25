import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.*;
import ghidra.program.model.mem.*;
import ghidra.program.model.listing.*;
import java.util.*;

// DumpVtable3.java <rtti-name-string-hexaddr> : find words equal to the RTTI name pointer (that's typeinfo+4),
// derive typeinfo, then find the word equal to typeinfo (vtable+4) and dump function slots.
public class DumpVtable3 extends GhidraScript {
    private List<Address> findAll(Memory mem, long v) throws Exception {
        byte[] pat = new byte[] { (byte) (v & 0xff), (byte) ((v >> 8) & 0xff), (byte) ((v >> 16) & 0xff), (byte) ((v >> 24) & 0xff) };
        List<Address> res = new ArrayList<>();
        Address a = mem.findBytes(mem.getMinAddress(), mem.getMaxAddress(), pat, null, true, monitor);
        while (a != null && res.size() < 8) {
            res.add(a);
            Address next = a.next();
            if (next == null) break;
            a = mem.findBytes(next, mem.getMaxAddress(), pat, null, true, monitor);
        }
        return res;
    }

    public void run() throws Exception {
        Memory mem = currentProgram.getMemory();
        for (String s : getScriptArgs()) {
            long nameAddr = Long.parseLong(s, 16);
            println("=== name str 0x" + Long.toHexString(nameAddr));
            for (Address p : findAll(mem, nameAddr)) {
                long typeinfo = p.getOffset() - 4;
                println("  name ptr at " + p + " => typeinfo 0x" + Long.toHexString(typeinfo));
                for (Address q : findAll(mem, typeinfo)) {
                    long vt = q.getOffset() - 4;
                    println("    typeinfo ptr at " + q + " => vtable 0x" + Long.toHexString(vt));
                    for (int i = 0; i < 30; i++) {
                        try {
                            int fn = mem.getInt(toAddr(q.getOffset() + 4 + i * 4L));
                            println("      [" + i + "] 0x" + Integer.toHexString(fn) + (fn == 0 ? " (null)" : ""));
                        } catch (Exception e) { break; }
                    }
                }
            }
        }
    }
}
