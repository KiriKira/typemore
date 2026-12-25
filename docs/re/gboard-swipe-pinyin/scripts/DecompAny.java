import ghidra.app.script.GhidraScript;
import ghidra.app.decompiler.*;
import ghidra.program.model.address.*;
import ghidra.program.model.listing.*;
import ghidra.program.model.symbol.*;

public class DecompAny extends GhidraScript {
    public void run() throws Exception {
        DecompInterface di = new DecompInterface();
        di.openProgram(currentProgram);
        for (String s : getScriptArgs()) {
            Address a = currentProgram.getAddressFactory().getAddress(s);
            Function f = getFunctionContaining(a);
            if (f == null) {
                println("creating func at " + a);
                f = createFunction(a, null);
                if (f == null) { println("createFunction failed at "+a); continue; }
            }
            println("=== FUNC " + f.getEntryPoint() + " " + f.getName());
            DecompileResults res = di.decompileFunction(f, 180, monitor);
            if (!res.decompileCompleted()) { println("decompile failed: " + res.getErrorMessage()); continue; }
            println(res.getDecompiledFunction().getC());
        }
    }
}
