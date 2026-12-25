import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.*;
import ghidra.program.model.listing.*;
import ghidra.program.model.symbol.*;

public class RefsTo extends GhidraScript {
    public void run() throws Exception {
        for (String s : getScriptArgs()) {
            Address a = currentProgram.getAddressFactory().getAddress(s);
            println("=== refs to " + a);
            ReferenceIterator it = currentProgram.getReferenceManager().getReferencesTo(a);
            int n=0;
            while (it.hasNext()) {
                Reference r = it.next();
                Address from = r.getFromAddress();
                Function f = getFunctionContaining(from);
                println("  from " + from + " type=" + r.getReferenceType() + " func=" + (f==null?null:f.getEntryPoint()+" "+f.getName()));
                n++;
            }
            println("  total " + n);
        }
    }
}
