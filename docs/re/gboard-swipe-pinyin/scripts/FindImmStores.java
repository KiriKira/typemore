import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.*;
import ghidra.program.model.listing.*;

// FindImmStores.java <hexoffset> ... : find instructions whose text mentions #0x<offset>, report function.
public class FindImmStores extends GhidraScript {
    public void run() throws Exception {
        java.util.List<String> offs = new java.util.ArrayList<>();
        for (String s : getScriptArgs()) offs.add(s.toLowerCase());
        InstructionIterator it = currentProgram.getListing().getInstructions(true);
        int n = 0;
        while (it.hasNext()) {
            Instruction ins = it.next();
            String t = ins.toString().toLowerCase();
            for (String o : offs) {
                if (t.contains("#0x" + o) || t.contains(",0x" + o)) {
                    Function f = getFunctionContaining(ins.getAddress());
                    println(ins.getAddress() + " " + (f == null ? "noFunc" : f.getEntryPoint() + " " + f.getName()) + " : " + ins.toString());
                    n++;
                    break;
                }
            }
            if (n > 400) { println("... truncated"); break; }
        }
        println("total " + n);
    }
}
