package com.passforge

import android.app.Application
import com.passforge.data.KeePassRepository

class PassForgeApplication : Application() {
    
    val repository: KeePassRepository by lazy {
        KeePassRepository.getInstance(this)
    }
}
