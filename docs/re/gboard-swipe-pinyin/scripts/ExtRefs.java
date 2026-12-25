import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.*;
import ghidra.program.model.listing.*;
import ghidra.program.model.symbol.*;

public class ExtRefs extends GhidraScript {
    public void run() throws Exception {
        for (String s : getScriptArgs()) {
            println("=== ext " + s);
            SymbolTable st = currentProgram.getSymbolTable();
            SymbolIterator it = st.getAllSymbols(true);
            int n=0;
            while (it.hasNext()) {
                Symbol sym = it.next();
                if (!sym.getName().equals(s)) continue;
                Address a = sym.getAddress();
                ReferenceIterator rit = currentProgram.getReferenceManager().getReferencesTo(a);
                int c=0;
                while (rit.hasNext() && c<40) {
                    Reference r = rit.next();
                    Function f = getFunctionContaining(r.getFromAddress());
                    println("  ref " + r.getFromAddress() + " " + r.getReferenceType() + " " + (f==null?null:f.getEntryPoint()+" "+f.getName()));
                    c++;
                }
                println("  sym " + sym.getName() + " at " + a + " refs " + c);
                n++;
            }
            println("  symbols matched " + n);
        }
    }
}
