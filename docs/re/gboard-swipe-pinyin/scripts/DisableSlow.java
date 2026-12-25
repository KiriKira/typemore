import ghidra.app.script.GhidraScript;
import ghidra.framework.options.Options;
import ghidra.program.model.listing.Program;
public class DisableSlow extends GhidraScript {
    public void run() throws Exception {
        Options opts = currentProgram.getOptions(Program.ANALYSIS_PROPERTIES);
        for (String name : opts.getOptionNames()) {
            String v = String.valueOf(opts.getObject(name, null));
            println("ANOPT: " + name + " = " + v);
            if (name.toLowerCase().contains("decompiler") && (v.equals("true") || v.equals("false"))) {
                try { opts.setBoolean(name, false); println("DISABLED " + name); } catch (Exception e) { println("cant " + e); }
            }
        }
    }
}
