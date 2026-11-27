/*
 * Copyright 2026 Google LLC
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

package com.sohamw03.mediasearch

import android.app.Application
import com.sohamw03.mediasearch.data.IndexCatalog
import com.sohamw03.mediasearch.data.IndexImporter
import com.sohamw03.mediasearch.data.IndexSidecars
import com.sohamw03.mediasearch.data.ModelStore

class MediaSearchApplication : Application() {
  override fun onCreate() {
    super.onCreate()
    // Put back an index parked by an interrupted import or switch before anything opens the
    // vector store. Both helpers only touch file metadata (header read, JSON catalog).
    IndexImporter.recoverInterruptedImport(this)
    IndexCatalog.recoverInterruptedActivation(this)
    IndexSidecars.migrateLegacyIfNeeded(this, IndexCatalog.activeVersionId(this))
    ModelStore.init(this)
  }
}
