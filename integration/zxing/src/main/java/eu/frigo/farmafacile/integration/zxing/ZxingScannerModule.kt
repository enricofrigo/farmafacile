package eu.frigo.farmafacile.integration.zxing

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import eu.frigo.farmafacile.core.scanner.BarcodeFrameAnalyzerFactory
import eu.frigo.farmafacile.core.scanner.ImageBarcodeDecoder
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class ZxingScannerModule {

    @Binds
    @Singleton
    abstract fun bindBarcodeFrameAnalyzerFactory(
        impl: ZxingBarcodeFrameAnalyzerFactory
    ): BarcodeFrameAnalyzerFactory

    @Binds
    @Singleton
    abstract fun bindImageBarcodeDecoder(
        impl: ZxingImageBarcodeDecoder
    ): ImageBarcodeDecoder
}
