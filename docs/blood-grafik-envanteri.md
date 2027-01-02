# Blood grafik ve animasyon envanteri

Bu liste kaynak taramasıdır. Bir dosyada Blood kullanılması bütün ekranın taşındığını göstermez.
Kabul için veri, eksenler, etiketler, çizim, yakınlaştırma, dokunma, erişilebilirlik ve kare süresi ayrı sınanır.
Mum grafiği, RSI, MACD, EMA ve ATR Blood'dadır (ADR-0130); değerin yeri ve hareketin hesabı da Blood'dadır (ADR-0133). Android çizim katmanı ve yerel OpenGL köprüsü ayrı izlenir.
Statik resimler ve XML kaynakları tarama dışındadır. Yeni girişleri görmek için `python scripts/graphics-inventory.py --check` çalıştır.

116 kaynak dosyası

| Dosya | Kapsam | Durum |
|---|---|---|
| [MainActivity.kt](../app/src/main/java/dev/clavent/MainActivity.kt) | Çizim, Hareket | Compose geçişi · açılma, solma, dönme |
| [BubblePanel.kt](../app/src/main/java/dev/clavent/bubble/BubblePanel.kt) | Çizim | Android boyar · sabit işaret, çizgi ya da bölücü |
| [BubblePill.kt](../app/src/main/java/dev/clavent/bubble/BubblePill.kt) | Hareket | Compose geçişi · açılma, solma, dönme |
| [CycleChart.kt](../app/src/main/java/dev/clavent/budget/ui/CycleChart.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [InvestDistribution.kt](../app/src/main/java/dev/clavent/budget/ui/InvestDistribution.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [InvestOverview.kt](../app/src/main/java/dev/clavent/budget/ui/InvestOverview.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [MoneyCharts.kt](../app/src/main/java/dev/clavent/budget/ui/MoneyCharts.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [PriceSpark.kt](../app/src/main/java/dev/clavent/budget/ui/PriceSpark.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [AgentFace.kt](../app/src/main/java/dev/clavent/crew/AgentFace.kt) | Çizim | Android boyar · sabit işaret, çizgi ya da bölücü |
| [ExamGrid.kt](../app/src/main/java/dev/clavent/exam/ui/ExamGrid.kt) | Çizim | Android boyar · sabit işaret, çizgi ya da bölücü |
| [GoalCharts.kt](../app/src/main/java/dev/clavent/goals/ui/GoalCharts.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [GoalsScreen.kt](../app/src/main/java/dev/clavent/goals/ui/GoalsScreen.kt) | Çizim | Android boyar · sabit işaret, çizgi ya da bölücü |
| [WaterWidget.kt](../app/src/main/java/dev/clavent/health/WaterWidget.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [FoundPage.kt](../app/src/main/java/dev/clavent/health/ui/FoundPage.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [HealthTodayCards.kt](../app/src/main/java/dev/clavent/health/ui/HealthTodayCards.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [LabPage.kt](../app/src/main/java/dev/clavent/health/ui/LabPage.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [MindTab.kt](../app/src/main/java/dev/clavent/health/ui/MindTab.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [NormalView.kt](../app/src/main/java/dev/clavent/health/ui/NormalView.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [NormalWidget.kt](../app/src/main/java/dev/clavent/health/ui/NormalWidget.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [TrialPage.kt](../app/src/main/java/dev/clavent/health/ui/TrialPage.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [WatchPage.kt](../app/src/main/java/dev/clavent/health/ui/WatchPage.kt) | Çizim | Android boyar · sabit işaret, çizgi ya da bölücü |
| [WeekChart.kt](../app/src/main/java/dev/clavent/health/ui/WeekChart.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [WeekView.kt](../app/src/main/java/dev/clavent/health/ui/WeekView.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [LiveDockUi.kt](../app/src/main/java/dev/clavent/live/LiveDockUi.kt) | Çizim | Android boyar · sabit işaret, çizgi ya da bölücü |
| [LiveStrip.kt](../app/src/main/java/dev/clavent/live/LiveStrip.kt) | Çizim | Hesap Blood'da · Android boyar |
| [OppParts.kt](../app/src/main/java/dev/clavent/opportunity/ui/OppParts.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [TrialChart.kt](../app/src/main/java/dev/clavent/opportunity/ui/TrialChart.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [ClaventMascotView.kt](../app/src/main/java/dev/clavent/quick/ClaventMascotView.kt) | Çizim | Hesap Blood'da · Android boyar |
| [QuickSheet.kt](../app/src/main/java/dev/clavent/quick/QuickSheet.kt) | Hareket | Compose geçişi · açılma, solma, dönme |
| [MatchPage.kt](../app/src/main/java/dev/clavent/sports/ui/MatchPage.kt) | Çizim | Android boyar · sabit işaret, çizgi ya da bölücü |
| [CoffeeUi.kt](../app/src/main/java/dev/clavent/support/CoffeeUi.kt) | Çizim | Android boyar · sabit işaret, çizgi ya da bölücü |
| [StarUi.kt](../app/src/main/java/dev/clavent/support/StarUi.kt) | Çizim | Hesap Blood'da · Android boyar |
| [ChatComposer.kt](../app/src/main/java/dev/clavent/ui/ChatComposer.kt) | Çizim | Android boyar · sabit işaret, çizgi ya da bölücü |
| [ChatRow.kt](../app/src/main/java/dev/clavent/ui/ChatRow.kt) | Hareket | Compose geçişi · açılma, solma, dönme |
| [ChatScreen.kt](../app/src/main/java/dev/clavent/ui/ChatScreen.kt) | Hareket | Compose geçişi · açılma, solma, dönme |
| [ChecklistPreview.kt](../app/src/main/java/dev/clavent/ui/ChecklistPreview.kt) | Çizim | Android boyar · sabit işaret, çizgi ya da bölücü |
| [ClaventSplash.kt](../app/src/main/java/dev/clavent/ui/ClaventSplash.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [JobSentence.kt](../app/src/main/java/dev/clavent/ui/JobSentence.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [JobTable.kt](../app/src/main/java/dev/clavent/ui/JobTable.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [ProviderAddPage.kt](../app/src/main/java/dev/clavent/ui/ProviderAddPage.kt) | Hareket | Compose geçişi · açılma, solma, dönme |
| [ProviderPage.kt](../app/src/main/java/dev/clavent/ui/ProviderPage.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [ReachPage.kt](../app/src/main/java/dev/clavent/ui/ReachPage.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [TraceScreen.kt](../app/src/main/java/dev/clavent/ui/TraceScreen.kt) | Çizim, Grafik, Hareket | Hesap Blood'da · Android boyar |
| [AtlasView.kt](../app/src/main/java/dev/clavent/ui/chat/AtlasView.kt) | Hareket | Compose geçişi · açılma, solma, dönme |
| [ComposerField.kt](../app/src/main/java/dev/clavent/ui/chat/ComposerField.kt) | Hareket | Compose geçişi · açılma, solma, dönme |
| [DrawerOrbit.kt](../app/src/main/java/dev/clavent/ui/chat/DrawerOrbit.kt) | Çizim | Android boyar · sabit işaret, çizgi ya da bölücü |
| [EmptyChat.kt](../app/src/main/java/dev/clavent/ui/chat/EmptyChat.kt) | Hareket | Compose geçişi · açılma, solma, dönme |
| [HelpersDrawing.kt](../app/src/main/java/dev/clavent/ui/chat/HelpersDrawing.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [JobLine.kt](../app/src/main/java/dev/clavent/ui/chat/JobLine.kt) | Hareket | Compose geçişi · açılma, solma, dönme |
| [JobStepsCard.kt](../app/src/main/java/dev/clavent/ui/chat/JobStepsCard.kt) | Hareket | Compose geçişi · açılma, solma, dönme |
| [LiveBackgroundCard.kt](../app/src/main/java/dev/clavent/ui/chat/LiveBackgroundCard.kt) | Çizim, Grafik, Hareket | Hesap Blood'da · Android boyar |
| [LiveCompanion.kt](../app/src/main/java/dev/clavent/ui/chat/LiveCompanion.kt) | Çizim, Hareket | Hesap Blood'da · Android boyar |
| [ThreadShell.kt](../app/src/main/java/dev/clavent/ui/chat/ThreadShell.kt) | Hareket | Compose geçişi · açılma, solma, dönme |
| [ThreadVoice.kt](../app/src/main/java/dev/clavent/ui/chat/ThreadVoice.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [TourLight.kt](../app/src/main/java/dev/clavent/ui/chat/TourLight.kt) | Çizim | Android boyar · sabit işaret, çizgi ya da bölücü |
| [Universe.kt](../app/src/main/java/dev/clavent/ui/chat/Universe.kt) | Çizim, Hareket | Hesap Blood'da · Android boyar |
| [WorkCloud.kt](../app/src/main/java/dev/clavent/ui/chat/WorkCloud.kt) | Çizim, Hareket | Hesap Blood'da · Android boyar |
| [WorkNowView.kt](../app/src/main/java/dev/clavent/ui/chat/WorkNowView.kt) | Çizim | Android boyar · sabit işaret, çizgi ya da bölücü |
| [CandleChart.kt](../app/src/main/java/dev/clavent/ui/futures/CandleChart.kt) | Çizim, Grafik | Blood hesabı ve sahnesi |
| [ChartTab.kt](../app/src/main/java/dev/clavent/ui/futures/ChartTab.kt) | Grafik | Görsel değil · veri ya da kural hesabı |
| [LabPage.kt](../app/src/main/java/dev/clavent/ui/futures/LabPage.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [LearnedPage.kt](../app/src/main/java/dev/clavent/ui/futures/LearnedPage.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [LessonsChart.kt](../app/src/main/java/dev/clavent/ui/futures/LessonsChart.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [LessonsChartState.kt](../app/src/main/java/dev/clavent/ui/futures/LessonsChartState.kt) | Grafik | Görsel değil · veri ya da kural hesabı |
| [LimitSheet.kt](../app/src/main/java/dev/clavent/ui/futures/LimitSheet.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [MiniChart.kt](../app/src/main/java/dev/clavent/ui/futures/MiniChart.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [ReportPage.kt](../app/src/main/java/dev/clavent/ui/futures/ReportPage.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [StrategyCharts.kt](../app/src/main/java/dev/clavent/ui/futures/StrategyCharts.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [TodayPage.kt](../app/src/main/java/dev/clavent/ui/futures/TodayPage.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [TogetherPage.kt](../app/src/main/java/dev/clavent/ui/futures/TogetherPage.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [TradePage.kt](../app/src/main/java/dev/clavent/ui/futures/TradePage.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [VadeliParts.kt](../app/src/main/java/dev/clavent/ui/futures/VadeliParts.kt) | Çizim | Android boyar · sabit işaret, çizgi ya da bölücü |
| [VotesViews.kt](../app/src/main/java/dev/clavent/ui/futures/VotesViews.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [WhyPage.kt](../app/src/main/java/dev/clavent/ui/futures/WhyPage.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [GapDrawings.kt](../app/src/main/java/dev/clavent/ui/gaps/GapDrawings.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [HomeDayLine.kt](../app/src/main/java/dev/clavent/ui/home/HomeDayLine.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [HomeHero.kt](../app/src/main/java/dev/clavent/ui/home/HomeHero.kt) | Çizim | Android boyar · sabit işaret, çizgi ya da bölücü |
| [MindCharts.kt](../app/src/main/java/dev/clavent/ui/mind/MindCharts.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [MindLook.kt](../app/src/main/java/dev/clavent/ui/mind/MindLook.kt) | Grafik | Hesap Blood'da · Android boyar |
| [NightParts.kt](../app/src/main/java/dev/clavent/ui/owntools/NightParts.kt) | Çizim | Android boyar · sabit işaret, çizgi ya da bölücü |
| [OwnToolDrawings.kt](../app/src/main/java/dev/clavent/ui/owntools/OwnToolDrawings.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [AgentPerformanceCard.kt](../app/src/main/java/dev/clavent/ui/settings/AgentPerformanceCard.kt) | Çizim, Grafik | Hesap Blood'da · Android boyar |
| [Connections.kt](../app/src/main/java/dev/clavent/ui/settings/Connections.kt) | Çizim | Android boyar · sabit işaret, çizgi ya da bölücü |
| [SetupStepCard.kt](../app/src/main/java/dev/clavent/ui/setup/SetupStepCard.kt) | Hareket | Compose geçişi · açılma, solma, dönme |
| [Components.kt](../app/src/main/java/dev/clavent/ui/theme/Components.kt) | Hareket | Compose geçişi · açılma, solma, dönme |
| [Glass.kt](../app/src/main/java/dev/clavent/ui/theme/Glass.kt) | Çizim, Hareket | Android boyar · sabit işaret, çizgi ya da bölücü |
| [SearchFocus.kt](../app/src/main/java/dev/clavent/ui/theme/SearchFocus.kt) | Hareket | Compose geçişi · açılma, solma, dönme |
| [WindowNight.kt](../app/src/main/java/dev/clavent/ui/theme/WindowNight.kt) | Çizim | Android boyar · sabit işaret, çizgi ya da bölücü |
| [WordSentence.kt](../app/src/main/java/dev/clavent/ui/theme/WordSentence.kt) | Çizim | Android boyar · sabit işaret, çizgi ya da bölücü |
| [Waking.kt](../app/src/main/java/dev/clavent/ui/welcome/Waking.kt) | Çizim, Hareket | Hesap Blood'da · Android boyar |
| [WelcomePages.kt](../app/src/main/java/dev/clavent/ui/welcome/WelcomePages.kt) | Çizim, Hareket | Compose geçişi · açılma, solma, dönme |
| [WelcomeScreen.kt](../app/src/main/java/dev/clavent/ui/welcome/WelcomeScreen.kt) | Hareket | Compose geçişi · açılma, solma, dönme |
| [ChartGeometry.kt](../brain/src/main/java/dev/clavent/brain/ChartGeometry.kt) | Grafik | Blood / JNI |
| [Candle.kt](../futures/src/main/java/dev/clavent/futures/Candle.kt) | Grafik | Görsel değil · veri ya da kural hesabı |
| [CandleHistory.kt](../futures/src/main/java/dev/clavent/futures/CandleHistory.kt) | Grafik | Görsel değil · veri ya da kural hesabı |
| [ChartInput.kt](../futures/src/main/java/dev/clavent/futures/ChartInput.kt) | Grafik | Görsel değil · veri ya da kural hesabı |
| [FuturesTools.kt](../futures/src/main/java/dev/clavent/futures/FuturesTools.kt) | Grafik | Görsel değil · veri ya da kural hesabı |
| [Indicators.kt](../futures/src/main/java/dev/clavent/futures/Indicators.kt) | Grafik | Blood hesabı ve sahnesi |
| [MarketSnapshot.kt](../futures/src/main/java/dev/clavent/futures/MarketSnapshot.kt) | Grafik | Görsel değil · veri ya da kural hesabı |
| [StrategyExpr.kt](../futures/src/main/java/dev/clavent/futures/StrategyExpr.kt) | Grafik | Görsel değil · veri ya da kural hesabı |
| [jni.c](../native/beyin/jni.c) | JNI | Blood / JNI |
| [kopru.blood](../native/beyin/kopru/kopru.blood) | JNI | Blood / JNI |
| [body.blood](../native/beyin/marrow/core/body.blood) | Yerel çizim | Blood kaynağı |
| [day.blood](../native/beyin/marrow/core/day.blood) | Yerel çizim | Blood kaynağı |
| [draw.blood](../native/beyin/marrow/core/draw.blood) | Yerel çizim | Blood kaynağı |
| [files.blood](../native/beyin/marrow/core/files.blood) | Yerel çizim | Blood kaynağı |
| [glb.blood](../native/beyin/marrow/core/glb.blood) | Yerel çizim | Blood kaynağı |
| [level.blood](../native/beyin/marrow/core/level.blood) | Yerel çizim | Blood kaynağı |
| [host.c](../native/beyin/marrow/platform/android/host.c) | Yerel çizim | Yerel OpenGL köprüsü |
| [render.c](../native/beyin/marrow/platform/render/render.c) | Yerel çizim | Yerel OpenGL köprüsü |
| [exports.blood](../native/beyin/oyun/exports.blood) | Yerel çizim | Blood kaynağı |
| [scene.blood](../native/beyin/oyun/scene.blood) | Yerel çizim | Blood kaynağı |
| [PdfDocumentRenderer.kt](../tools/src/main/java/dev/clavent/tools/document/PdfDocumentRenderer.kt) | Çizim | Belge ya da video çıktısı · Android boyar |
| [VideoAssembleTool.kt](../tools/src/main/java/dev/clavent/tools/media/VideoAssembleTool.kt) | Çizim | Belge ya da video çıktısı · Android boyar |
| [LiveTouch.kt](../tools/src/main/java/dev/clavent/tools/screen/LiveTouch.kt) | Çizim | Hesap Blood'da · Android boyar |
| [SetOfMarks.kt](../tools/src/main/java/dev/clavent/tools/screen/SetOfMarks.kt) | Çizim | Belge ya da video çıktısı · Android boyar |
