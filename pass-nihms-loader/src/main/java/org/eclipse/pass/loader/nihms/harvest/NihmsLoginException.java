/*
 * Copyright 2026 Johns Hopkins University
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
package org.eclipse.pass.loader.nihms.harvest;

/**
 * Thrown when the login to NIHMS does not complete.
 */
public class NihmsLoginException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message the reason the login did not complete
     */
    public NihmsLoginException(String message) {
        super(message);
    }

}
