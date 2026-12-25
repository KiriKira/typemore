import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.*;
import ghidra.program.model.mem.*;

// Dump the (ptr,len) string-fragment table used by FUN_00e3b060 to build feature names.
public class DumpFeatNames extends GhidraScript {
    public void run() throws Exception {
        Memory mem = currentProgram.getMemory();
        long datAddr = 0x00e3b4d0L;          // DAT_00e3b4d0 (pointer table base)
        int base = mem.getInt(toAddr(datAddr));
        println("DAT_00e3b4d0 int value = 0x" + Integer.toHexString(base));
        long tableBase = (base & 0xffffffffL) + 0xe3b15aL;
        println("tableBase = 0x" + Long.toHexString(tableBase));
        for (int i = 0; i < 16; i++) {
            Address e = toAddr(tableBase + i * 8L);
            int p = mem.getInt(e);
            int len = mem.getInt(e.add(4));
            if (p == 0 && len == 0) { println("  [" + i + "] null"); continue; }
            if (len < 0 || len > 256) { println("  [" + i + "] ptr=0x" + Integer.toHexString(p) + " badlen=" + len); continue; }
            byte[] buf = new byte[len];
            try {
                mem.getBytes(toAddr(p & 0xffffffffL), buf);
            } catch (Exception ex) {
                println("  [" + i + "] ptr=0x" + Integer.toHexString(p) + " len=" + len + " READFAIL " + ex);
                continue;
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : buf) sb.append((char) (b & 0xff));
            println("  [" + i + "] ptr=0x" + Integer.toHexString(p) + " len=" + len + " str=\"" + sb + "\"");
        }
    }
}
