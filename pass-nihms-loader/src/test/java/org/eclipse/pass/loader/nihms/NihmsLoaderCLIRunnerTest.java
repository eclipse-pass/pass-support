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
import java.util.List;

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
    public void testHarvestThenLoadEachBatch(@TempDir Path tempDir) throws IOException {
        Path older = Files.createFile(tempDir.resolve("nihms_monitor_older.csv"));
        Path newer = Files.createFile(tempDir.resolve("nihms_monitor_newer.csv"));
        NihmsHarvester harvester = mock(NihmsHarvester.class);
        NihmsTransformLoadService service = mock(NihmsTransformLoadService.class);
        when(harvester.harvest(6, 4)).thenReturn(List.of(older, newer));

        new NihmsLoaderCLIRunner(harvester, service, 3, 2).run("--harvestMonths", "6", "--batchMonths", "4");

        InOrder inOrder = inOrder(harvester, service);
        inOrder.verify(harvester).harvest(6, 4);
        inOrder.verify(service).transformAndLoadFile(older);
        inOrder.verify(service).transformAndLoadFile(newer);
        assertFalse(Files.exists(older));
        assertFalse(Files.exists(newer));
        assertTrue(Files.exists(tempDir.resolve("nihms_monitor_older.csv.done")));
        assertTrue(Files.exists(tempDir.resolve("nihms_monitor_newer.csv.done")));
    }

    @Test
    public void testDefaultHarvestAndBatchMonths(@TempDir Path tempDir) throws IOException {
        Path downloaded = Files.createFile(tempDir.resolve("nihms_monitor.csv"));
        NihmsHarvester harvester = mock(NihmsHarvester.class);
        NihmsTransformLoadService service = mock(NihmsTransformLoadService.class);
        when(harvester.harvest(3, 2)).thenReturn(List.of(downloaded));

        new NihmsLoaderCLIRunner(harvester, service, 3, 2).run();

        InOrder inOrder = inOrder(harvester, service);
        inOrder.verify(harvester).harvest(3, 2);
        inOrder.verify(service).transformAndLoadFile(downloaded);
    }

}
