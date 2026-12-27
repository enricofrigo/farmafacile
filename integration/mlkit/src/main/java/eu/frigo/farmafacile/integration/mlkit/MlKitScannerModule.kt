package eu.frigo.farmafacile.integration.mlkit

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import eu.frigo.farmafacile.core.scanner.BarcodeFrameAnalyzerFactory
import eu.frigo.farmafacile.core.scanner.ImageBarcodeDecoder
import eu.frigo.farmafacile.core.scanner.ImageTextRecognizer
import eu.frigo.farmafacile.core.scanner.TextOcrFrameAnalyzerFactory
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class MlKitScannerModule {

    @Binds
    @Singleton
    abstract fun bindBarcodeFrameAnalyzerFactory(
        impl: MlKitBarcodeFrameAnalyzerFactory
    ): BarcodeFrameAnalyzerFactory

    @Binds
    @Singleton
    abstract fun bindImageBarcodeDecoder(
        impl: MlKitImageBarcodeDecoder
    ): ImageBarcodeDecoder

    @Binds
    @Singleton
    abstract fun bindTextOcrFrameAnalyzerFactory(
        impl: MlKitTextOcrFrameAnalyzerFactory
    ): TextOcrFrameAnalyzerFactory

    @Binds
    @Singleton
    abstract fun bindImageTextRecognizer(
        impl: MlKitImageTextRecognizer
    ): ImageTextRecognizer
}
