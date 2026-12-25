import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.*;
import ghidra.program.model.listing.*;
import java.util.*;

public class Disasm extends GhidraScript {
    public void run() throws Exception {
        for (String s : getScriptArgs()) {
            Address a = currentProgram.getAddressFactory().getAddress(s);
            Function f = getFunctionContaining(a);
            if (f == null) { println("no func "+a); continue; }
            println("=== FUNC " + f.getEntryPoint() + " " + f.getName());
            InstructionIterator it = currentProgram.getListing().getInstructions(f.getBody(), true);
            while (it.hasNext()) {
                Instruction i = it.next();
                StringBuilder sb = new StringBuilder();
                sb.append(i.getAddress()).append("  ").append(i.getMnemonicString()).append("  ");
                for (int j = 0; j < i.getNumOperands(); j++) {
                    sb.append(i.getDefaultOperandRepresentation(j)).append(" ");
                }
                println(sb.toString());
            }
        }
    }
}
