import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.*;
import ghidra.program.model.listing.*;
import ghidra.program.model.mem.*;
import ghidra.program.model.symbol.*;

public class MemDump extends GhidraScript {
    public void run() throws Exception {
        String[] args = getScriptArgs();
        Address a = currentProgram.getAddressFactory().getAddress(args[0]);
        int n = Integer.parseInt(args[1]);
        Memory mem = currentProgram.getMemory();
        for (int i = 0; i < n; i++) {
            Address p = a.add(i*4);
            try {
                int v = mem.getInt(p);
                StringBuilder sb = new StringBuilder();
                sb.append(p).append(": ").append(String.format("%08x", v));
                Address va = currentProgram.getAddressFactory().getDefaultAddressSpace().getAddress(Integer.toUnsignedLong(v));
                if (mem.contains(va)) {
                    Data d = currentProgram.getListing().getDataAt(va);
                    if (d != null) sb.append("  -> ").append(d.toString());
                }
                Function f = getFunctionAt(a.add(0)); 
                println(sb.toString());
            } catch (Exception e) { println(p + ": ERR " + e); }
        }
        // show functions containing nearby
        Function f = getFunctionContaining(a);
        println("funcContaining=" + (f==null?null:f.getEntryPoint()+" "+f.getName()));
        ReferenceIterator it = currentProgram.getReferenceManager().getReferencesTo(a);
        while (it.hasNext()) { Reference r = it.next();
            Function rf = getFunctionContaining(r.getFromAddress());
            println("ref from " + r.getFromAddress() + " " + r.getReferenceType() + " func=" + (rf==null?null:rf.getEntryPoint()+" "+rf.getName()));
        }
    }
}
