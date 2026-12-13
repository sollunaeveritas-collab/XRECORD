import React, { useCallback, useEffect, useState } from "react";
import {
  ActivityIndicator,
  Alert,
  AppState,
  PermissionsAndroid,
  Platform,
  SafeAreaView,
  ScrollView,
  StyleSheet,
  Switch,
  Text,
  TextInput,
  TouchableOpacity,
  View,
} from "react-native";
import { StatusBar } from "expo-status-bar";
import XRecordNative, { type XRecordSettings } from "xrecord-native";

const DEFAULTS = {
  sensitivity: 5,
  tapX: 0,
  tapY: 0,
  tapDelayMs: 0,
  dotSize: 4,
  dotOpacity: 100,
  dotOffsetX: 0,
  dotOffsetY: 0,
  dotEnabled: false,
  colorSensorEnabled: true,
  colorTriggerLimit: 1,
  colorTolerance: 14,
  referenceDelaySeconds: 3,
  referenceChangeThreshold: 35,
  panelButtonSize: 64,
  panelOpacity: 95,
  panelLocked: false,
};

const numberValue = (value: string, min: number, max: number, fallback: number) => {
  const parsed = Number.parseInt(value, 10);
  return Math.max(min, Math.min(max, Number.isFinite(parsed) ? parsed : fallback));
};

export default function App() {
  const [loading, setLoading] = useState(true);
  const [started, setStarted] = useState(false);
  const [dotEnabled, setDotEnabled] = useState(DEFAULTS.dotEnabled);
  const [hits, setHits] = useState(0);
  const [last, setLast] = useState("Ожидание запуска");
  const [latency, setLatency] = useState<number | null>(null);

  const [sensitivity, setSensitivity] = useState(String(DEFAULTS.sensitivity));
  const [colorSensorEnabled, setColorSensorEnabled] = useState(DEFAULTS.colorSensorEnabled);
  const [colorTriggerLimit, setColorTriggerLimit] = useState(String(DEFAULTS.colorTriggerLimit));
  const [colorTolerance, setColorTolerance] = useState(String(DEFAULTS.colorTolerance));
  const [referenceDelaySeconds, setReferenceDelaySeconds] = useState(String(DEFAULTS.referenceDelaySeconds));
  const [referenceChangeThreshold, setReferenceChangeThreshold] = useState(String(DEFAULTS.referenceChangeThreshold));

  const [coordX, setCoordX] = useState("0");
  const [coordY, setCoordY] = useState("0");
  const [tapDelay, setTapDelay] = useState(String(DEFAULTS.tapDelayMs));
  const [screenWidth, setScreenWidth] = useState(0);
  const [screenHeight, setScreenHeight] = useState(0);

  const [dotSize, setDotSize] = useState(String(DEFAULTS.dotSize));
  const [dotOpacity, setDotOpacity] = useState(String(DEFAULTS.dotOpacity));
  const [dotOffsetX, setDotOffsetX] = useState(String(DEFAULTS.dotOffsetX));
  const [dotOffsetY, setDotOffsetY] = useState(String(DEFAULTS.dotOffsetY));

  const [panelButtonSize, setPanelButtonSize] = useState(String(DEFAULTS.panelButtonSize));
  const [panelOpacity, setPanelOpacity] = useState(String(DEFAULTS.panelOpacity));
  const [panelLocked, setPanelLocked] = useState(DEFAULTS.panelLocked);

  const [overlay, setOverlay] = useState(false);
  const [accessibility, setAccessibility] = useState(false);

  const refreshPermissions = useCallback(async () => {
    try {
      const [overlayAllowed, accessibilityEnabled] = await Promise.all([
        XRecordNative.isOverlayAllowed(),
        XRecordNative.isAccessibilityEnabled(),
      ]);
      setOverlay(overlayAllowed);
      setAccessibility(accessibilityEnabled);
    } catch {
      setOverlay(false);
      setAccessibility(false);
    }
  }, []);

  const loadSettings = useCallback(async () => {
    try {
      const values: XRecordSettings = await XRecordNative.getSettings();
      setSensitivity(String(values.sensitivity ?? DEFAULTS.sensitivity));
      setColorSensorEnabled(values.colorSensorEnabled ?? DEFAULTS.colorSensorEnabled);
      setColorTriggerLimit(String(values.colorTriggerLimit ?? DEFAULTS.colorTriggerLimit));
      setColorTolerance(String(values.colorTolerance ?? DEFAULTS.colorTolerance));
      setReferenceDelaySeconds(String(values.referenceDelaySeconds ?? DEFAULTS.referenceDelaySeconds));
      setReferenceChangeThreshold(String(values.referenceChangeThreshold ?? DEFAULTS.referenceChangeThreshold));
      setCoordX(String(values.tapX ?? 0));
      setCoordY(String(values.tapY ?? 0));
      setTapDelay(String(values.tapDelayMs ?? DEFAULTS.tapDelayMs));
      setScreenWidth(values.screenWidth ?? 0);
      setScreenHeight(values.screenHeight ?? 0);
      setDotSize(String(values.dotSize ?? DEFAULTS.dotSize));
      setDotOpacity(String(values.dotOpacity ?? DEFAULTS.dotOpacity));
      setDotOffsetX(String(values.dotOffsetX ?? DEFAULTS.dotOffsetX));
      setDotOffsetY(String(values.dotOffsetY ?? DEFAULTS.dotOffsetY));
      setDotEnabled(values.dotEnabled ?? DEFAULTS.dotEnabled);
      setPanelButtonSize(String(values.panelButtonSize ?? DEFAULTS.panelButtonSize));
      setPanelOpacity(String(values.panelOpacity ?? DEFAULTS.panelOpacity));
      setPanelLocked(values.panelLocked ?? DEFAULTS.panelLocked);
    } catch (error: any) {
      setLast("Не удалось загрузить настройки: " + (error?.message || "ошибка"));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    loadSettings();
    refreshPermissions();
    const detectionSub = XRecordNative.addDetectionListener((event) => {
      setHits(typeof event.count === "number" ? event.count : (value) => value + 1);
      setLatency(typeof event.latencyMs === "number" ? event.latencyMs : null);
      setLast("Событие #" + event.count + " • Δ " + event.difference + " • " + event.latencyMs + " мс");
    });
    const pointSub = XRecordNative.addPointSelectedListener((point) => {
      setCoordX(String(point.x));
      setCoordY(String(point.y));
      setLast("Точка касания выбрана: X " + point.x + ", Y " + point.y);
    });
    const appStateSub = AppState.addEventListener("change", (state) => {
      if (state === "active") {
        refreshPermissions();
        loadSettings();
      }
    });
    return () => {
      detectionSub.remove();
      pointSub.remove();
      appStateSub.remove();
    };
  }, [loadSettings, refreshPermissions]);

  const requestNotificationPermission = async () => {
    if (Platform.OS !== "android" || Number(Platform.Version) < 33) return true;
    try {
      const result = await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.POST_NOTIFICATIONS);
      if (result === PermissionsAndroid.RESULTS.GRANTED) return true;
      Alert.alert(
        "Уведомления отключены",
        "Android не разрешил уведомления XRecorder. Служба может работать, но уведомление о записи экрана не будет отображаться в шторке."
      );
      return false;
    } catch {
      return false;
    }
  };

  const saveMonitorSettings = async () => {
    const nextSensitivity = numberValue(sensitivity, 1, 60, DEFAULTS.sensitivity);
    const nextLimit = numberValue(colorTriggerLimit, 0, 100, DEFAULTS.colorTriggerLimit);
    const nextTolerance = numberValue(colorTolerance, 1, 60, DEFAULTS.colorTolerance);
    const nextReferenceDelay = numberValue(referenceDelaySeconds, 1, 60, DEFAULTS.referenceDelaySeconds);
    const nextReferenceThreshold = numberValue(referenceChangeThreshold, 1, 150, DEFAULTS.referenceChangeThreshold);
    await XRecordNative.setSensitivity(nextSensitivity);
    await XRecordNative.setColorSensorSettings(colorSensorEnabled, nextLimit, nextTolerance, nextReferenceDelay, nextReferenceThreshold);
    setSensitivity(String(nextSensitivity));
    setColorTriggerLimit(String(nextLimit));
    setColorTolerance(String(nextTolerance));
    setReferenceDelaySeconds(String(nextReferenceDelay));
    setReferenceChangeThreshold(String(nextReferenceThreshold));
    setLast("Настройки обнаружения сохранены");
  };

  const saveTapSettings = async () => {
    const maxX = Math.max(0, screenWidth - 1);
    const maxY = Math.max(0, screenHeight - 1);
    const x = numberValue(coordX, 0, maxX || 99999, 0);
    const y = numberValue(coordY, 0, maxY || 99999, 0);
    const delay = numberValue(tapDelay, 0, 2000, 0);
    await XRecordNative.setTapPoint(x, y);
    await XRecordNative.setTapDelay(delay);
    setCoordX(String(x));
    setCoordY(String(y));
    setTapDelay(String(delay));
    setLast("Координаты сохранены: X " + x + ", Y " + y);
  };

  const saveDotSettings = async () => {
    const size = numberValue(dotSize, 2, 20, DEFAULTS.dotSize);
    const opacity = numberValue(dotOpacity, 0, 100, DEFAULTS.dotOpacity);
    const x = numberValue(dotOffsetX, -500, 500, DEFAULTS.dotOffsetX);
    const y = numberValue(dotOffsetY, -500, 500, DEFAULTS.dotOffsetY);
    await XRecordNative.setDotSettings(size, opacity, x, y);
    setDotSize(String(size));
    setDotOpacity(String(opacity));
    setDotOffsetX(String(x));
    setDotOffsetY(String(y));
    setLast("Настройки центральной точки сохранены");
  };

  const savePanelSettings = async () => {
    const size = numberValue(panelButtonSize, 48, 140, DEFAULTS.panelButtonSize);
    const opacity = numberValue(panelOpacity, 0, 100, DEFAULTS.panelOpacity);
    await XRecordNative.setPanelSettings(size, opacity, panelLocked);
    setPanelButtonSize(String(size));
    setPanelOpacity(String(opacity));
    setLast(panelLocked ? "Кнопки сохранены и заблокированы" : "Внешний вид плавающей панели сохранён");
  };

  const start = async () => {
    try {
      await saveMonitorSettings();
      await saveTapSettings();
      await requestNotificationPermission();
      const overlayAllowed = await XRecordNative.isOverlayAllowed();
      const accessibilityEnabled = await XRecordNative.isAccessibilityEnabled();
      setOverlay(overlayAllowed);
      setAccessibility(accessibilityEnabled);
      if (!overlayAllowed) {
        await XRecordNative.requestOverlayPermission();
        Alert.alert("Разрешение", "Разрешите показ поверх других приложений, вернитесь в XRecorder и нажмите «Плей» ещё раз.");
        return;
      }
      if (!accessibilityEnabled) {
        Alert.alert("Специальные возможности", "Включите службу XRecorder в настройках специальных возможностей Android. После возврата приложение автоматически перепроверит разрешение.", [
          { text: "Позже", style: "cancel" },
          { text: "Открыть настройки", onPress: () => XRecordNative.openAccessibilitySettings() },
        ]);
        return;
      }
      await XRecordNative.startMonitoring();
      setStarted(true);
      setLast("Мониторинг запущен");
    } catch (error: any) {
      setLast("Ошибка запуска: " + (error?.message || "неизвестная ошибка"));
    }
  };

  const stop = async () => {
    try {
      await XRecordNative.stopMonitoring();
    } catch {}
    setStarted(false);
    setLast("Мониторинг остановлен");
  };

  const toggleDot = async () => {
    try {
      const next = !dotEnabled;
      if (next && !(await XRecordNative.isOverlayAllowed())) {
        await XRecordNative.requestOverlayPermission();
        Alert.alert("Разрешение", "Разрешите показ поверх других приложений, затем включите точку повторно.");
        return;
      }
      await XRecordNative.setDotMode(next);
      setDotEnabled(next);
    } catch (error: any) {
      Alert.alert("Центральная точка", error?.message || "Не удалось изменить режим точки");
    }
  };

  const openAccessibility = async () => {
    await XRecordNative.openAccessibilitySettings();
  };

  const field = (
    label: string,
    value: string,
    setter: (next: string) => void,
    maxLength = 6,
    helper?: string
  ) => (
    <View style={styles.field}>
      <Text style={styles.fieldLabel}>{label}</Text>
      <TextInput
        value={value}
        onChangeText={(text) => setter(text.replace(/[^0-9-]/g, "").slice(0, maxLength))}
        keyboardType="numbers-and-punctuation"
        selectTextOnFocus
        style={styles.input}
      />
      {helper ? <Text style={styles.helper}>{helper}</Text> : null}
    </View>
  );

  const saveButton = (label: string, action: () => void) => (
    <TouchableOpacity style={styles.saveButton} onPress={() => action()} activeOpacity={0.85}>
      <Text style={styles.saveButtonText}>{label}</Text>
    </TouchableOpacity>
  );

  if (loading) {
    return (
      <SafeAreaView style={styles.loading}>
        <ActivityIndicator size="large" color="#69D6B2" />
        <Text style={styles.loadingText}>Загрузка XRecorder…</Text>
      </SafeAreaView>
    );
  }

  return (
    <SafeAreaView style={styles.root}>
      <StatusBar style="light" />
      <ScrollView contentContainerStyle={styles.page} keyboardShouldPersistTaps="handled">
        <View style={styles.header}>
          <View style={styles.logoBox}><Text style={styles.logoMark}>X</Text></View>
          <View style={styles.headerCopy}>
            <Text style={styles.brand}>XRecorder</Text>
            <Text style={styles.tagline}>SMART SCREEN DETECTION</Text>
          </View>
          <View style={[styles.stateDot, { backgroundColor: started ? "#69D6B2" : "#647184" }]} />
        </View>

        <View style={styles.hero}>
          <View style={styles.heroTop}>
            <Text style={styles.eyebrow}>УПРАВЛЕНИЕ</Text>
            <View style={[styles.statusPill, started ? styles.statusActive : styles.statusIdle]}>
              <Text style={styles.statusText}>{started ? "РАБОТАЕТ" : "ОСТАНОВЛЕНО"}</Text>
            </View>
          </View>
          <Text style={styles.heroTitle}>Контроль изменений экрана</Text>
          <Text style={styles.heroDescription}>
            Мониторинг и центральная точка управляются независимо друг от друга.
          </Text>
          <TouchableOpacity style={[styles.primaryButton, started && styles.pauseButton]} onPress={started ? stop : start} activeOpacity={0.86}>
            <Text style={styles.primaryIcon}>{started ? "Ⅱ" : "▶"}</Text>
            <Text style={styles.primaryText}>{started ? "ПАУЗА" : "ПЛЕЙ"}</Text>
          </TouchableOpacity>
          <TouchableOpacity style={styles.dotToggle} onPress={toggleDot} activeOpacity={0.85}>
            <View style={[styles.toggleIndicator, dotEnabled && styles.toggleIndicatorOn]} />
            <Text style={styles.dotToggleText}>{dotEnabled ? "Точка включена отдельно" : "Включить точку отдельно"}</Text>
            <Text style={styles.chevron}>›</Text>
          </TouchableOpacity>
        </View>

        <Text style={styles.sectionTitle}>РАЗРЕШЕНИЯ ANDROID</Text>
        <View style={styles.card}>
          <View style={styles.permissionRow}>
            <View style={styles.permissionIcon}><Text style={styles.permissionIconText}>▣</Text></View>
            <View style={styles.permissionCopy}>
              <Text style={styles.itemTitle}>Поверх других приложений</Text>
              <Text style={styles.itemSubtitle}>Нужно для плавающей панели и точки</Text>
            </View>
            <Text style={[styles.permissionState, overlay ? styles.good : styles.bad]}>{overlay ? "ВКЛ" : "ВЫКЛ"}</Text>
          </View>
          <View style={styles.divider} />
          <View style={styles.permissionRow}>
            <View style={styles.permissionIcon}><Text style={styles.permissionIconText}>⌁</Text></View>
            <View style={styles.permissionCopy}>
              <Text style={styles.itemTitle}>Специальные возможности</Text>
              <Text style={styles.itemSubtitle}>Нужно для выполнения выбранного касания</Text>
            </View>
            <Text style={[styles.permissionState, accessibility ? styles.good : styles.bad]}>{accessibility ? "ВКЛ" : "ВЫКЛ"}</Text>
          </View>
          <View style={styles.permissionActions}>
            <TouchableOpacity style={styles.outlineButton} onPress={async () => { if (!overlay) await XRecordNative.requestOverlayPermission(); else await openAccessibility(); }}>
              <Text style={styles.outlineButtonText}>{!overlay ? "ПОКАЗ ПОВЕРХ ПРИЛОЖЕНИЙ" : "НАСТРОЙКИ СПЕЦВОЗМОЖНОСТЕЙ"}</Text>
            </TouchableOpacity>
            <TouchableOpacity style={styles.refreshButton} onPress={refreshPermissions}>
              <Text style={styles.refreshText}>ПРОВЕРИТЬ</Text>
            </TouchableOpacity>
          </View>
          <Text style={styles.helperBlock}>
            Android не разрешает приложениям самостоятельно включать специальные возможности. После возврата сюда разрешения проверяются заново.
          </Text>
        </View>

        <Text style={styles.sectionTitle}>ОБНАРУЖЕНИЕ</Text>
        <View style={styles.card}>
          <Text style={styles.cardLead}>Чувствительность определяет, насколько заметным должно быть изменение изображения.</Text>
          <View style={styles.fieldRow}>
            {field("Чувствительность (1–60)", sensitivity, setSensitivity, 2, "По умолчанию: 5")}
          </View>
          <View style={styles.switchRow}>
            <View style={styles.switchCopy}>
              <Text style={styles.itemTitle}>Датчик цвета</Text>
              <Text style={styles.itemSubtitle}>Срабатывает при появлении заданной цветовой области</Text>
            </View>
            <Switch value={colorSensorEnabled} onValueChange={setColorSensorEnabled} trackColor={{ false: "#364253", true: "#2F9B7C" }} thumbColor={colorSensorEnabled ? "#D5FFF1" : "#AAB4C2"} />
          </View>
          <View style={styles.fieldRow}>
            {field("Срабатываний за запуск", colorTriggerLimit, setColorTriggerLimit, 3, "1 — один раз; 0 — без ограничения")}
          </View>
          <View style={styles.divider} />
          <Text style={styles.itemTitle}>РЕЖИМ 2 — ФИКСАЦИЯ ЦВЕТА</Text>
          <Text style={styles.helperBlock}>Отдельная фиолетовая кнопка на экране. После обратного отсчёта фиксирует цвет в центре и выполняет одно касание при его изменении.</Text>
          <View style={styles.fieldRow}>
            {field("Задержка фиксации (сек)", referenceDelaySeconds, setReferenceDelaySeconds, 2, "От 1 до 60 секунд")}
            {field("Порог изменения цвета", referenceChangeThreshold, setReferenceChangeThreshold, 3, "Чем выше, тем сильнее должно измениться изображение")}
          </View>
          {saveButton("СОХРАНИТЬ НАСТРОЙКИ ОБНАРУЖЕНИЯ", saveMonitorSettings)}
        </View>

        <Text style={styles.sectionTitle}>ПАРАМЕТРЫ КАСАНИЯ</Text>
        <View style={styles.card}>
          <Text style={styles.cardLead}>Координаты задаются в физических пикселях текущего экрана.</Text>
          <View style={styles.resolutionPill}>
            <Text style={styles.resolutionText}>РАЗРЕШЕНИЕ УСТРОЙСТВА: {screenWidth || "—"} × {screenHeight || "—"} px</Text>
          </View>
          <View style={styles.fieldRow}>
            {field("Координата X", coordX, setCoordX, 6, "От левого края")}
            {field("Координата Y", coordY, setCoordY, 6, "От верхнего края")}
          </View>
          <View style={styles.fieldRow}>
            {field("Задержка перед касанием (мс)", tapDelay, setTapDelay, 4, "0–2000 мс")}
          </View>
          <View style={styles.buttonPair}>
            <TouchableOpacity style={styles.outlineButton} onPress={async () => {
              try { await XRecordNative.openPointPicker(); }
              catch (error: any) { Alert.alert("Выбор точки", error?.message || "Включите специальные возможности XRecorder."); }
            }}>
              <Text style={styles.outlineButtonText}>ВЫБРАТЬ НА ЭКРАНЕ</Text>
            </TouchableOpacity>
            {saveButton("СОХРАНИТЬ", saveTapSettings)}
          </View>
        </View>

        <Text style={styles.sectionTitle}>ЦЕНТРАЛЬНАЯ ТОЧКА</Text>
        <View style={styles.card}>
          <Text style={styles.cardLead}>Небольшая точка поверх экрана. Она не перехватывает касания.</Text>
          <View style={styles.fieldRow}>
            {field("Размер (2–20 dp)", dotSize, setDotSize, 2, "По умолчанию: 4")}
            {field("Непрозрачность (0–100%)", dotOpacity, setDotOpacity, 3)}
          </View>
          <Text style={styles.helperBlock}>Точка всегда находится по центру экрана.</Text>
          {saveButton("СОХРАНИТЬ НАСТРОЙКИ ТОЧКИ", saveDotSettings)}
        </View>

        <Text style={styles.sectionTitle}>ПЛАВАЮЩАЯ ПАНЕЛЬ</Text>
        <View style={styles.card}>
          <Text style={styles.cardLead}>Четыре отдельные квадратные кнопки: прицел, Play, Stop и режим 2. Геометрические значки рисуются по центру без смещения. Каждую кнопку можно перемещать отдельно.</Text>
          <View style={styles.panelPreview}>
            {[
              { icon: "◎", color: "#536579" },
              { icon: "▶", color: "#159B78" },
              { icon: "■", color: "#B94C58" },
              { icon: "◉", color: "#8052B8" },
            ].map((item, index) => (
              <View key={index} style={[styles.previewControl, {
                width: Math.min(numberValue(panelButtonSize, 48, 140, 64), 58),
                height: Math.min(numberValue(panelButtonSize, 48, 140, 64), 58),
                opacity: numberValue(panelOpacity, 0, 100, 95) / 100,
                backgroundColor: item.color,
                borderRadius: 10,
              }]}>
                <Text style={styles.previewPlayText}>{item.icon}</Text>
              </View>
            ))}
          </View>
          <View style={styles.switchRow}>
            <View style={styles.switchCopy}>
              <Text style={styles.itemTitle}>Заблокировать кнопки</Text>
              <Text style={styles.itemSubtitle}>После блокировки кнопки нажимаются, но их нельзя случайно сдвинуть</Text>
            </View>
            <Switch value={panelLocked} onValueChange={setPanelLocked} trackColor={{ false: "#364253", true: "#2F9B7C" }} thumbColor={panelLocked ? "#D5FFF1" : "#AAB4C2"} />
          </View>
          <View style={styles.fieldRow}>
            {field("Размер кнопок (48–140 dp)", panelButtonSize, setPanelButtonSize, 3)}
            {field("Непрозрачность (0–100%)", panelOpacity, setPanelOpacity, 3)}
          </View>
          {saveButton("СОХРАНИТЬ ПАНЕЛЬ", savePanelSettings)}
        </View>

        <Text style={styles.sectionTitle}>СТАТИСТИКА СЕАНСА</Text>
        <View style={styles.statsRow}>
          <View style={styles.statCard}>
            <Text style={styles.statNumber}>{hits}</Text>
            <Text style={styles.statCaption}>ОБНАРУЖЕНИЙ</Text>
          </View>
          <View style={styles.statCard}>
            <Text style={styles.statNumber}>{latency === null ? "—" : latency + " мс"}</Text>
            <Text style={styles.statCaption}>ОБРАБОТКА</Text>
          </View>
        </View>
        <View style={styles.lastCard}>
          <Text style={styles.itemTitle}>Последнее событие</Text>
          <Text style={styles.lastText}>{last}</Text>
        </View>

        <Text style={styles.footer}>XRecorder 3.0 • Настройки сохраняются на устройстве</Text>
      </ScrollView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: "#080D14" },
  loading: { flex: 1, backgroundColor: "#080D14", alignItems: "center", justifyContent: "center" },
  loadingText: { marginTop: 14, color: "#AAB6C5", fontSize: 13 },
  page: { padding: 18, paddingBottom: 48 },
  header: { flexDirection: "row", alignItems: "center", marginTop: 8, marginBottom: 22 },
  logoBox: { width: 48, height: 48, borderRadius: 15, backgroundColor: "#2B9B7C", alignItems: "center", justifyContent: "center", shadowColor: "#2B9B7C", shadowOpacity: 0.28, shadowRadius: 12, elevation: 5 },
  logoMark: { fontSize: 29, fontWeight: "900", color: "#FFFFFF" },
  headerCopy: { marginLeft: 12 },
  brand: { fontSize: 23, fontWeight: "900", color: "#F4F7FA", letterSpacing: 0.4 },
  tagline: { marginTop: 3, color: "#7D8B9D", fontSize: 8, letterSpacing: 1.8, fontWeight: "800" },
  stateDot: { marginLeft: "auto", width: 10, height: 10, borderRadius: 8 },
  hero: { padding: 19, borderRadius: 23, backgroundColor: "#131D29", borderWidth: 1, borderColor: "#273748" },
  heroTop: { flexDirection: "row", alignItems: "center", justifyContent: "space-between" },
  eyebrow: { color: "#8EA0B3", fontSize: 9, letterSpacing: 1.6, fontWeight: "900" },
  statusPill: { paddingHorizontal: 10, paddingVertical: 6, borderRadius: 20 },
  statusActive: { backgroundColor: "#164A3C" },
  statusIdle: { backgroundColor: "#293646" },
  statusText: { color: "#DDFBF1", fontSize: 8, fontWeight: "900", letterSpacing: 0.7 },
  heroTitle: { marginTop: 17, color: "#F7F9FC", fontSize: 23, fontWeight: "900", letterSpacing: -0.5 },
  heroDescription: { marginTop: 8, color: "#A4B1C0", fontSize: 12, lineHeight: 19 },
  primaryButton: { marginTop: 18, height: 58, borderRadius: 15, backgroundColor: "#2B9B7C", flexDirection: "row", alignItems: "center", justifyContent: "center", gap: 12, shadowColor: "#2B9B7C", shadowOpacity: 0.2, shadowRadius: 12, elevation: 4 },
  pauseButton: { backgroundColor: "#BE5961" },
  primaryIcon: { color: "#FFFFFF", fontSize: 19, fontWeight: "900" },
  primaryText: { color: "#FFFFFF", fontSize: 12, letterSpacing: 1.4, fontWeight: "900" },
  dotToggle: { flexDirection: "row", alignItems: "center", marginTop: 13, padding: 12, borderRadius: 12, backgroundColor: "#1C2937" },
  toggleIndicator: { width: 9, height: 9, borderRadius: 9, backgroundColor: "#69798B", marginRight: 10 },
  toggleIndicatorOn: { backgroundColor: "#69D6B2" },
  dotToggleText: { color: "#D5DEE8", fontSize: 11, fontWeight: "700" },
  chevron: { color: "#9EADBD", fontSize: 23, marginLeft: "auto", marginTop: -3 },
  sectionTitle: { color: "#8595A9", fontSize: 9, fontWeight: "900", letterSpacing: 1.7, marginTop: 25, marginBottom: 10 },
  card: { backgroundColor: "#111A25", borderRadius: 17, borderWidth: 1, borderColor: "#243242", padding: 15 },
  cardLead: { color: "#A6B4C4", fontSize: 11, lineHeight: 17, marginBottom: 5 },
  permissionRow: { flexDirection: "row", alignItems: "center", paddingVertical: 8 },
  permissionIcon: { width: 34, height: 34, borderRadius: 11, backgroundColor: "#202E3C", alignItems: "center", justifyContent: "center" },
  permissionIconText: { color: "#75D5B4", fontSize: 17, fontWeight: "800" },
  permissionCopy: { flex: 1, marginLeft: 10 },
  itemTitle: { color: "#ECF2F7", fontSize: 11, fontWeight: "800" },
  itemSubtitle: { color: "#8090A2", fontSize: 9, lineHeight: 14, marginTop: 3 },
  permissionState: { fontSize: 8, fontWeight: "900", letterSpacing: 0.5 },
  good: { color: "#69D6B2" },
  bad: { color: "#E78C91" },
  divider: { height: 1, backgroundColor: "#263442", marginVertical: 5 },
  permissionActions: { flexDirection: "row", alignItems: "center", gap: 8, marginTop: 12 },
  outlineButton: { flex: 1, minHeight: 43, borderRadius: 11, borderWidth: 1, borderColor: "#3A4B5D", alignItems: "center", justifyContent: "center", paddingHorizontal: 10 },
  outlineButtonText: { color: "#D8E3ED", fontSize: 8, fontWeight: "900", letterSpacing: 0.4, textAlign: "center" },
  refreshButton: { minHeight: 43, paddingHorizontal: 12, borderRadius: 11, backgroundColor: "#263747", alignItems: "center", justifyContent: "center" },
  refreshText: { color: "#BEEBDD", fontSize: 8, fontWeight: "900" },
  helperBlock: { color: "#7E8DA0", fontSize: 9, lineHeight: 15, marginTop: 11 },
  fieldRow: { flexDirection: "row", gap: 11, alignItems: "flex-start", marginTop: 12 },
  field: { flex: 1, minWidth: 0 },
  fieldLabel: { color: "#D4DEE8", fontSize: 9, fontWeight: "800", lineHeight: 14 },
  input: { marginTop: 7, minHeight: 45, borderRadius: 11, backgroundColor: "#202C39", borderWidth: 1, borderColor: "#2D3C4B", color: "#F5F7FA", fontSize: 15, paddingHorizontal: 12, paddingVertical: 9 },
  helper: { color: "#78889A", fontSize: 8, marginTop: 5, lineHeight: 12 },
  switchRow: { flexDirection: "row", alignItems: "center", justifyContent: "space-between", marginTop: 17, paddingTop: 12, borderTopWidth: 1, borderTopColor: "#263442" },
  switchCopy: { flex: 1, paddingRight: 12 },
  saveButton: { marginTop: 14, minHeight: 45, borderRadius: 11, backgroundColor: "#236E5C", alignItems: "center", justifyContent: "center", paddingHorizontal: 12 },
  saveButtonText: { color: "#E9FFF7", fontSize: 9, fontWeight: "900", letterSpacing: 0.65 },
  resolutionPill: { alignSelf: "flex-start", marginTop: 9, paddingHorizontal: 10, paddingVertical: 7, borderRadius: 8, backgroundColor: "#1D2D3B" },
  resolutionText: { color: "#8FD8BF", fontSize: 8, fontWeight: "900", letterSpacing: 0.4 },
  buttonPair: { flexDirection: "row", gap: 9, marginTop: 2 },
  panelPreview: { flexDirection: "row", alignItems: "center", justifyContent: "center", gap: 8, padding: 12, backgroundColor: "#202C39", borderRadius: 16, marginTop: 10 },
  previewControl: { borderRadius: 14, borderWidth: 1, borderColor: "#55FFFFFF", alignItems: "center", justifyContent: "center" },
  previewPlayText: { color: "#FFFFFF", fontSize: 10, fontWeight: "900", letterSpacing: 0.7 },
  previewClose: { borderRadius: 50, backgroundColor: "#273444", alignItems: "center", justifyContent: "center" },
  previewCloseText: { color: "#FFFFFF", fontSize: 21, fontWeight: "500" },
  statsRow: { flexDirection: "row", gap: 10 },
  statCard: { flex: 1, borderRadius: 15, backgroundColor: "#121D29", borderWidth: 1, borderColor: "#263545", padding: 15 },
  statNumber: { color: "#F3F7FA", fontSize: 22, fontWeight: "900" },
  statCaption: { color: "#8292A5", fontSize: 8, fontWeight: "900", letterSpacing: 0.8, marginTop: 5 },
  lastCard: { marginTop: 11, borderRadius: 15, backgroundColor: "#111A25", borderWidth: 1, borderColor: "#243242", padding: 15 },
  lastText: { color: "#AAB8C8", fontSize: 11, lineHeight: 17, marginTop: 7 },
  footer: { textAlign: "center", color: "#637285", fontSize: 9, marginTop: 25 },
});
