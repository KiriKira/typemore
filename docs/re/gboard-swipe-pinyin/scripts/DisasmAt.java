import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.*;
import ghidra.program.model.listing.*;

public class DisasmAt extends GhidraScript {
    public void run() throws Exception {
        for (String s : getScriptArgs()) {
            Address a = currentProgram.getAddressFactory().getAddress(s);
            Instruction i = currentProgram.getListing().getInstructionAt(a);
            println("at " + a + " instr=" + (i==null?null:i.toString()));
            InstructionIterator it = currentProgram.getListing().getInstructions(a, true);
            int n=0;
            while (it.hasNext() && n<80) { println(it.next().toString()); n++; }
        }
    }
}
