import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.*;
import ghidra.program.model.listing.*;

public class CleanBogus extends GhidraScript {
    public void run() throws Exception {
        for (String s : getScriptArgs()) {
            Address a = currentProgram.getAddressFactory().getAddress(s);
            Function f = null;
            FunctionIterator it = currentProgram.getFunctionManager().getFunctions(a, true);
            while (it.hasNext()) {
                Function x = it.next();
                if (x.getEntryPoint().equals(a)) f = x;
            }
            if (f == null) { println("no function at " + a); continue; }
            println("removing " + f.getEntryPoint() + " " + f.getName());
            currentProgram.getFunctionManager().removeFunction(f.getEntryPoint());
        }
    }
}
