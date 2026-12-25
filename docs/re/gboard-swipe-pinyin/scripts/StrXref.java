import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.*;
import ghidra.program.model.listing.*;
import ghidra.program.model.mem.*;
import ghidra.program.model.symbol.*;
import java.util.*;

public class StrXref extends GhidraScript {
    public void run() throws Exception {
        for (String s : getScriptArgs()) {
            byte[] pat = s.getBytes("UTF-8");
            List<Address> found = new ArrayList<>();
            Address a = currentProgram.getMemory().findBytes(currentProgram.getMemory().getMinAddress(), currentProgram.getMemory().getMaxAddress(), pat, null, true, monitor);
            while (a != null) {
                found.add(a);
                Address next = a.next();
                if (next == null) break;
                a = currentProgram.getMemory().findBytes(next, currentProgram.getMemory().getMaxAddress(), pat, null, true, monitor);
                if (found.size() > 20) break;
            }
            println("=== STR " + s + " : " + found.size() + " occurrences");
            for (Address sa : found) {
                println("  at " + sa);
                for (Reference r : currentProgram.getReferenceManager().getReferencesTo(sa)) {
                    Address from = r.getFromAddress();
                    Function f = getFunctionContaining(from);
                    println("    ref from " + from + " type=" + r.getReferenceType() + " func=" + (f == null ? "null" : f.getEntryPoint() + " " + f.getName()));
                }
            }
        }
    }
}
