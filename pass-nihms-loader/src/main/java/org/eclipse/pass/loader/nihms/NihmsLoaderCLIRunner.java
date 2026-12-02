/*
 * Copyright 2024 Johns Hopkins University
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.eclipse.pass.loader.nihms;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import org.eclipse.pass.loader.nihms.harvest.NihmsHarvester;
import org.eclipse.pass.loader.nihms.load.NihmsTransformLoadService;
import org.kohsuke.args4j.CmdLineException;
import org.kohsuke.args4j.CmdLineParser;
import org.kohsuke.args4j.Option;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

/**
 * Downloads a CSV from the NIHMS institutional monitor, or uses the CSV file provided, and loads it into PASS.
 *
 * @author Russ Poetker (rpoetke1@jh.edu)
 */
@Component
public class NihmsLoaderCLIRunner implements CommandLineRunner {

    private static final Logger LOG = LoggerFactory.getLogger(NihmsLoaderCLIRunner.class);

    /** Appended to the name of a downloaded file once it has been loaded */
    private static final String DONE_SUFFIX = ".done";

    /**
     * Request for help/usage documentation
     */
    @Option(name = "-h", aliases = {"-help", "--help"}, usage = "print help message")
    private boolean help = false;

    @Option(name = "-m", aliases = {"-harvestMonths", "--harvestMonths"},
        usage = "Number of months of NIHMS activity to download, counting back from today. " +
            "Defaults to the nihmsetl.harvest.months property.")
    private Integer harvestMonths;

    @Option(name = "-f", aliases = {"-file", "--file"},
        usage = "Path of a CSV file previously downloaded from the NIHMS institutional monitor. " +
            "When set, nothing is downloaded from NIHMS and this file is loaded instead.")
    private File file;

    private final NihmsHarvester nihmsHarvester;
    private final NihmsTransformLoadService nihmsTransformLoadService;
    private final int defaultHarvestMonths;

    public NihmsLoaderCLIRunner(NihmsHarvester nihmsHarvester,
                                NihmsTransformLoadService nihmsTransformLoadService,
                                @Value("${nihmsetl.harvest.months}") int defaultHarvestMonths) {
        this.nihmsHarvester = nihmsHarvester;
        this.nihmsTransformLoadService = nihmsTransformLoadService;
        this.defaultHarvestMonths = defaultHarvestMonths;
    }

    @Override
    public void run(String... args) {
        CmdLineParser parser = new CmdLineParser(this);

        try {
            parser.parseArgument(args);
            /* Handle general options such as help, version */
            if (this.help) {
                parser.printUsage(System.err);
                System.exit(0);
            }

            if (this.file != null) {
                nihmsTransformLoadService.transformAndLoadFile(this.file.toPath());
            } else {
                int months = this.harvestMonths != null ? this.harvestMonths : defaultHarvestMonths;
                if (months < 1) {
                    throw new CmdLineException(parser, "harvestMonths must be at least 1", null);
                }
                Path downloaded = nihmsHarvester.harvest(months);
                nihmsTransformLoadService.transformAndLoadFile(downloaded);
                Files.move(downloaded, downloaded.resolveSibling(downloaded.getFileName() + DONE_SUFFIX));
            }
        } catch (CmdLineException e) {
            System.err.println(e.getMessage());
            parser.printUsage(System.err);
            System.exit(1);
        } catch (Exception e) {
            LOG.error("Error running the NIHMS Loader", e);
            System.exit(1);
        }
    }

}
