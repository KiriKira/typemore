import ghidra.app.script.GhidraScript;
import ghidra.app.cmd.disassemble.DisassembleCommand;
import ghidra.app.decompiler.*;
import ghidra.program.model.address.*;
import ghidra.program.model.lang.*;
import ghidra.program.model.listing.*;
import java.math.BigInteger;

// ForceDecomp.java <hexaddr> ... : force Thumb disassembly at addr (&~1), create function, decompile.
public class ForceDecomp extends GhidraScript {
    public void run() throws Exception {
        ProgramContext ctx = currentProgram.getProgramContext();
        Register tmode = ctx.getRegister("TMode");
        for (String s : getScriptArgs()) {
            long raw = Long.parseLong(s, 16);
            Address a = toAddr(raw & ~1L);
            println("=== target " + a + " raw=0x" + Long.toHexString(raw));
            Function f = getFunctionAt(a);
            if (f == null) {
                DisassembleCommand cmd = new DisassembleCommand(a, null, true);
                if (tmode != null) {
                    cmd.setInitialContext(new RegisterValue(tmode, BigInteger.ONE));
                }
                cmd.applyTo(currentProgram, monitor);
                f = createFunction(a, null);
            }
            if (f == null) { println("createFunction failed at " + a); continue; }
            println("  func " + f.getEntryPoint() + " body=" + f.getBody().getNumAddresses());
            DecompInterface di = new DecompInterface();
            di.setOptions(new DecompileOptions());
            di.openProgram(currentProgram);
            DecompileResults res = di.decompileFunction(f, 240, monitor);
            if (!res.decompileCompleted()) { println("decompile failed: " + res.getErrorMessage()); continue; }
            println(res.getDecompiledFunction().getC());
        }
    }
}
