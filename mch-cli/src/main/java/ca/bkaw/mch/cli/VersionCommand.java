package ca.bkaw.mch.cli;


import ca.bkaw.mch.MchVersion;
import picocli.CommandLine.Command;
import picocli.CommandLine.ExitCode;

import java.util.concurrent.Callable;

@Command(name = "version", description = "Show the version of mch.")
public class VersionCommand implements Callable<Integer> {
	@Override
	public Integer call() throws Exception {
		String version = VersionCommand.class.getPackage().getImplementationVersion();
		System.out.println("mch version " + (version != null ? version : "UNKNOWN")
			+ " with mch version number " + MchVersion.VERSION_NUMBER);
		return ExitCode.OK;
	}
}
