/*
 *
 *  * Copyright 2024 Johns Hopkins University
 *  *
 *  * Licensed under the Apache License, Version 2.0 (the "License");
 *  * you may not use this file except in compliance with the License.
 *  * You may obtain a copy of the License at
 *  *
 *  *     http://www.apache.org/licenses/LICENSE-2.0
 *  *
 *  * Unless required by applicable law or agreed to in writing, software
 *  * distributed under the License is distributed on an "AS IS" BASIS,
 *  * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  * See the License for the specific language governing permissions and
 *  * limitations under the License.
 *
 */
package org.eclipse.pass.loader.nihms;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.eclipse.pass.loader.nihms.harvest.NihmsHarvester;
import org.eclipse.pass.loader.nihms.load.NihmsTransformLoadService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InOrder;

/**
 * Checks that the runner downloads from NIHMS, loads the download, and marks it as done.
 */
public class NihmsLoaderCLIRunnerTest {

    @Test
    public void testHarvestThenLoad(@TempDir Path tempDir) throws IOException {
        Path downloaded = Files.createFile(tempDir.resolve("nihms_monitor_20260101000000.csv"));
        NihmsHarvester harvester = mock(NihmsHarvester.class);
        NihmsTransformLoadService service = mock(NihmsTransformLoadService.class);
        when(harvester.harvest(6)).thenReturn(downloaded);

        new NihmsLoaderCLIRunner(harvester, service, 3).run("--harvestMonths", "6");

        InOrder inOrder = inOrder(harvester, service);
        inOrder.verify(harvester).harvest(6);
        inOrder.verify(service).transformAndLoadFile(downloaded);
        assertFalse(Files.exists(downloaded));
        assertTrue(Files.exists(tempDir.resolve("nihms_monitor_20260101000000.csv.done")));
    }

    @Test
    public void testDefaultHarvestMonths(@TempDir Path tempDir) throws IOException {
        Path downloaded = Files.createFile(tempDir.resolve("nihms_monitor_20260101000000.csv"));
        NihmsHarvester harvester = mock(NihmsHarvester.class);
        NihmsTransformLoadService service = mock(NihmsTransformLoadService.class);
        when(harvester.harvest(3)).thenReturn(downloaded);

        new NihmsLoaderCLIRunner(harvester, service, 3).run();

        InOrder inOrder = inOrder(harvester, service);
        inOrder.verify(harvester).harvest(3);
        inOrder.verify(service).transformAndLoadFile(downloaded);
    }

}
