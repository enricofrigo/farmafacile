package eu.frigo.farmafacile.integration.mlkit

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import eu.frigo.farmafacile.core.scanner.BarcodeFrameAnalyzerFactory
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class MlKitScannerModule {

    @Binds
    @Singleton
    abstract fun bindBarcodeFrameAnalyzerFactory(
        impl: MlKitBarcodeFrameAnalyzerFactory
    ): BarcodeFrameAnalyzerFactory
}
