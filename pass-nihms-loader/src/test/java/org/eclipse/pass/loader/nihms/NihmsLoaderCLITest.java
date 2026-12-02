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

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.io.IOException;
import java.nio.file.Path;

import org.eclipse.pass.loader.nihms.harvest.NihmsHarvester;
import org.eclipse.pass.loader.nihms.load.NihmsTransformLoadService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * @author Russ Poetker (rpoetke1@jh.edu)
 */
@SpringBootTest(classes = NihmsLoaderCLI.class, args = {"--file", "some/nihms_monitor.csv"})
@TestPropertySource("classpath:test-application.properties")
public class NihmsLoaderCLITest {

    @MockitoBean NihmsHarvester nihmsHarvester;
    @MockitoBean NihmsTransformLoadService nihmsTransformLoadService;

    @Test
    public void testLoadFileWithoutHarvest() throws IOException {
        // GIVEN/WHEN
        // THEN
        verify(nihmsHarvester, never()).harvest(anyInt(), anyInt());
        verify(nihmsTransformLoadService).transformAndLoadFile(Path.of("some/nihms_monitor.csv"));
    }

}
