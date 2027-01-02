# Ayar sahipliği

Her ayarı kim değiştirir (#50, 2. bölüm; ADR-0131). `SettingOwnersTest` bu tabloyu kodla karşılaştırır: yeni bir ayar
buraya yazılmadan testler geçmez.

- **ajan**: alanın ajanı kullanıcı sınırı içinde değiştirir. Geçerli değerler, sınırın yönü ve sahibi `AreaSettings.kt` içindedir;
  değişiklik `SettingBook` kaydına girer, geri alınır, kilitlenir.
- **araç**: alanın kendi aracı değiştirir; kuralı ve geri alması yanında yazar.
- **kullanıcı**: yalnız ekrandan. Ajanın aracı bu anahtarı tanımaz.
- **durum**: ayar değil, uygulamanın kendi kaydı.

Yükseltme: hiçbir anahtarın adı ya da varsayılanı değişmedi; 1.14.0'ın değerleri aynı yerden okunur. Ajan kaydı
(`area-settings.json`) yoksa geçmiş boştur ve değerler olduğu gibi kalır.


## AppSettings

| Ayar | Kim | Anahtar, araç ya da neden |
|---|---|---|
| `setWorkMode` | kullanıcı | onay kuralı |
| `setTheme` | kullanıcı | görünüm, ses ya da kişisel tercih |
| `setLook` | kullanıcı | görünüm, ses ya da kişisel tercih |
| `setSpeakReplies` | kullanıcı | görünüm, ses ya da kişisel tercih |
| `setFuturesOpen` | kullanıcı | gerçek para |
| `setOtpOffer` | kullanıcı | güvenlik |
| `setSetupWizardDone` | durum |  |
| `setUserName` | kullanıcı | görünüm, ses ya da kişisel tercih |
| `setSuggestionNotifications` | ajan | `suggestion_notices` |
| `setProactiveEnabled` | kullanıcı | ana anahtar |
| `setProactiveApps` | kullanıcı | veri erişimi |
| `setProactiveDailyRequests` | ajan | `proactive_requests` |
| `setProactiveSource` | kullanıcı | veri erişimi |
| `setMindShare` | kullanıcı | veri erişimi |
| `setMindNight` | ajan | `mind_night` |
| `setMindDayWakes` | ajan | `mind_day_wakes` |
| `setOwnToolsPerWeek` | ajan | `own_tools_week` |
| `setProactiveNotifyLimit` | ajan | `proactive_notices` |
| `setProactiveSent` | durum |  |
| `setProactiveMonthSavingShown` | durum |  |
| `setProactiveLastEquity` | durum |  |
| `setNotifiedSuggestions` | durum |  |
| `setBankBills` | durum |  |
| `setSuggestionEvents` | durum |  |
| `setSeenSuggestions` | durum |  |
| `setDismissedSuggestions` | durum |  |
| `setClaventSuggestions` | durum |  |
| `setGroupEnabled` | kullanıcı | yetki |
| `setGuardA11y` | kullanıcı | yetki |
| `setPrivilegedBackend` | kullanıcı | yetki |
| `setDecision` | kullanıcı | hangi servise veri gider |
| `setEngine` | kullanıcı | eski motor kaydı |
| `setDshProvider` | kullanıcı | hesap |
| `setDshModel` | kullanıcı | kullanıcının modeli |
| `setDshEffort` | ajan | `thinking` |
| `setFinanceExempt` | kullanıcı | güvenlik |
| `setPersonality` | kullanıcı | görünüm, ses ya da kişisel tercih |
| `setAutoArchive` | ajan | `auto_archive` |
| `setSendOnSilence` | kullanıcı | görünüm, ses ya da kişisel tercih |
| `setAutoLearn` | kullanıcı | gizlilik |
| `setUseSavedMemory` | kullanıcı | gizlilik |
| `setAutoLearnSilently` | kullanıcı | gizlilik |
| `setNarration` | kullanıcı | görünüm, ses ya da kişisel tercih |
| `setVoiceApproval` | kullanıcı | onay kuralı |
| `setReadVoice` | kullanıcı | görünüm, ses ya da kişisel tercih |
| `setWakeWord` | kullanıcı | görünüm, ses ya da kişisel tercih |
| `setBargeIn` | kullanıcı | görünüm, ses ya da kişisel tercih |
| `setLiveMinutes` | kullanıcı | görünüm, ses ya da kişisel tercih |
| `setLiveBehind` | kullanıcı | görünüm, ses ya da kişisel tercih |
| `setLiveQuick` | kullanıcı | görünüm, ses ya da kişisel tercih |
| `setLiveTouchTakes` | kullanıcı | görünüm, ses ya da kişisel tercih |
| `setVoiceShowScreen` | kullanıcı | görünüm, ses ya da kişisel tercih |
| `setHandsFree` | kullanıcı | görünüm, ses ya da kişisel tercih |
| `setCoffeeGiven` | durum |  |
| `setCoffeeNextAt` | durum |  |
| `setStar` | durum |  |
| `setUpdateMode` | kullanıcı | güncelleme |
| `setTourDone` | durum |  |
| `setNightShift` | kullanıcı | yetki |
| `setBackupRoutes` | kullanıcı | hangi servise veri gider |
| `setOfflineNanoFallback` | kullanıcı | hangi modele gider |
| `setLightRoute` | araç | provider_assign_role; kart ister |
| `setSubagentRoute` | araç | provider_assign_role; kart ister |
| `setVisionRoute` | araç | provider_assign_role; kart ister |
| `setUnlockEnabled` | kullanıcı | yetki |
| `setLastUnlock` | durum |  |
| `setMemoryEnabled` | kullanıcı | veri erişimi |
| `setMemoryPausedUntil` | kullanıcı | veri erişimi |
| `setMemoryKeepDays` | kullanıcı | kısaltmak kayıt siler |
| `setMemoryExcluded` | kullanıcı | gizlilik |
| `setInvestAlerts` | ajan | `invest_alerts` |
| `setInvestNotesRanAt` | durum |  |
| `setInvestTold` | durum |  |
| `setMemoryDigest` | kullanıcı | ekran hafızasını modele verir |
| `setMemoryDir` | kullanıcı | dosya yeri |
| `setLastBackupAt` | durum |  |
| `setScreenLookShowPreview` | kullanıcı | gizlilik |
| `setBrowserIdleMinutes` | ajan | `browser_idle_minutes` |
| `setAgentJobsEnabled` | kullanıcı | yetki |
| `setCapabilityPick` | araç | provider_assign_role; kart ister |
| `setArchiveFilesEnabled` | kullanıcı | veri erişimi |
| `setArchiveFilesCamera` | kullanıcı | veri erişimi |
| `setArchiveFilesScreenshots` | kullanıcı | veri erişimi |
| `setArchiveFilesPdfFolder` | kullanıcı | veri erişimi |
| `setHabitMemoryJson` | durum |  |

## GoalPrefs

| Ayar | Kim | Anahtar, araç ya da neden |
|---|---|---|
| `setMenu` | kullanıcı | menü kısayolu |
| `setFree` | kullanıcı | hedeflerin sormadan yapabildiği |
| `setPerDay` | ajan | `goal_turns_day` |
| `setPerGoal` | ajan | `goal_turns_each` |
| `setAskUnderFull` | kullanıcı | onay kuralı |
| `setHealthNumbers` | kullanıcı | sağlık verisini modele açar |

## WrittenDigestPrefs

| Ayar | Kim | Anahtar, araç ya da neden |
|---|---|---|
| `setEnabled` | kullanıcı | görünüm, ses ya da kişisel tercih |
| `setMorningOn` | ajan | `digest_morning` |
| `setEveningOn` | ajan | `digest_evening` |
| `setMorningTime` | ajan | `digest_morning_time` |
| `setEveningTime` | ajan | `digest_evening_time` |

## SportsPrefs

| Ayar | Kim | Anahtar, araç ya da neden |
|---|---|---|
| `setRules` | araç | sports_set |
| `setFeed` | araç | sports_set; undo_feed ile geri döner |
| `setEnabled` | araç | sports_set; açmak kart ister |
| `setFollowed` | araç | sports_set |
| `setFavorite` | araç | sports_set |
| `setNotify` | ajan | `sports_alerts_*` |
| `setLockCard` | ajan | `sports_lock_card` |
| `setWatch` | araç | sports_watch |

## HealthPrefs

| Ayar | Kim | Anahtar, araç ya da neden |
|---|---|---|
| `setTracked` | kullanıcı | sağlık verisi |
| `setAuto` | kullanıcı | onay kuralı |
| `setLimits` | kullanıcı | sağlık uyarı sınırı |
| `setProposal` | araç | health_goal_propose; hedefi kullanıcı kabul eder |
| `setWaterAsk` | ajan | `water_reminder` |

## FuturesSettings

| Ayar | Kim | Anahtar, araç ya da neden |
|---|---|---|
| `setLossRule` | araç | futures_rule_propose; sabit tavanlar içinde, AgentRules geçmişi |
| `setAutoEntry` | kullanıcı | gerçek para |
| `setThreshold` | araç | futures_rule_propose; sabit tavanlar içinde, AgentRules geçmişi |
| `setUseTestnet` | kullanıcı | gerçek ya da deneme hesabı |
| `setKey` | kullanıcı | anahtar |
| `setLeverage` | araç | futures_rule_propose; sabit tavanlar içinde, AgentRules geçmişi |
| `setMarginMode` | araç | futures_rule_propose; sabit tavanlar içinde, AgentRules geçmişi |
| `setLossLimit` | araç | futures_rule_propose; sabit tavanlar içinde, AgentRules geçmişi |
| `setDailyTradeLimit` | araç | futures_rule_propose; sabit tavanlar içinde, AgentRules geçmişi |
| `setOpenPositionLimit` | araç | futures_rule_propose; sabit tavanlar içinde, AgentRules geçmişi |
| `setPaperAnalysisLimit` | araç | futures_rule_propose; sabit tavanlar içinde, AgentRules geçmişi |
| `setPaperStart` | araç | futures_rule_propose; sabit tavanlar içinde, AgentRules geçmişi |
| `setScanEnabled` | kullanıcı | taramayı kullanıcı açar |
| `setAutoWatchlist` | kullanıcı | izlenen coinler |
| `setScanIntervalMin` | araç | futures_rule_propose; sabit tavanlar içinde, AgentRules geçmişi |
