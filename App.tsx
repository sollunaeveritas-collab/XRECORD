import React, { useEffect, useState } from "react";
import { SafeAreaView, View, Text, TouchableOpacity, StyleSheet, ScrollView, TextInput, Alert } from "react-native";
import { StatusBar } from "expo-status-bar";
import XRecordNative from "xrecord-native";

export default function App() {
  const [started, setStarted] = useState(false);
  const [dotEnabled, setDotEnabled] = useState(false);
  const [hits, setHits] = useState(0);
  const [last, setLast] = useState("Ожидание запуска");
  const [sensitivity, setSensitivity] = useState("10");
  const [latency, setLatency] = useState<number | null>(null);
  const [overlay, setOverlay] = useState(false);
  const [accessibility, setAccessibility] = useState(false);
  const [coordX, setCoordX] = useState("540");
  const [coordY, setCoordY] = useState("1200");
  const [tapDelay, setTapDelay] = useState("0");
  const [dotSize, setDotSize] = useState("5");
  const [dotOpacity, setDotOpacity] = useState("100");
  const [dotOffsetX, setDotOffsetX] = useState("0");
  const [dotOffsetY, setDotOffsetY] = useState("0");

  const refreshPermissions = async () => {
    try { setOverlay(await XRecordNative.isOverlayAllowed()); } catch {}
    try { setAccessibility(await XRecordNative.isAccessibilityEnabled()); } catch {}
  };

  useEffect(() => {
    refreshPermissions();
    const sub = XRecordNative.addDetectionListener((event: any) => {
      setHits(typeof event.count === "number" ? event.count : v => v + 1);
      setLatency(typeof event.latencyMs === "number" ? event.latencyMs : null);
      setLast(`Изменение • Δ ${event.difference} • ${event.latencyMs ?? "—"} мс`);
    });
    return () => sub.remove();
  }, []);

  const start = async () => {
    try {
      await refreshPermissions();
      const value = Math.max(1, Math.min(60, Number.parseInt(sensitivity, 10) || 10));
      await XRecordNative.setSensitivity(value);
      setSensitivity(String(value));
      if (!overlay) {
        await XRecordNative.requestOverlayPermission();
        Alert.alert("Разрешение", "Включите «Поверх других приложений», вернитесь в XRecord и нажмите запуск ещё раз.");
        return;
      }
      if (!accessibility) {
        Alert.alert("Специальные возможности", "Для работы управляющих жестов включите XRecord в специальных возможностях Android.", [
          { text: "Позже", style: "cancel" },
          { text: "Открыть настройки", onPress: () => XRecordNative.openAccessibilitySettings() }
        ]);
        return;
      }
      await XRecordNative.startMonitoring();
      setStarted(true);
      setLast("Режим «С изменением» запущен");
    } catch (e: any) { setLast("Ошибка запуска: " + (e?.message || "неизвестная ошибка")); }
  };

  const stop = async () => {
    try { await XRecordNative.stopMonitoring(); } catch {}
    setStarted(false);
    setLast("Мониторинг остановлен");
  };

  const toggleDot = async () => {
    try {
      const next = !dotEnabled;
      if (next && !overlay) {
        await XRecordNative.requestOverlayPermission();
        Alert.alert("Разрешение", "Разрешите показ поверх других приложений, затем включите точку повторно.");
        return;
      }
      await XRecordNative.setDotMode(next);
      setDotEnabled(next);
    } catch (e: any) { Alert.alert("Центральная точка", e?.message || "Не удалось изменить режим точки"); }
  };

  const applyDot = async () => {
    const size = Math.max(2, Math.min(20, Number.parseInt(dotSize, 10) || 5));
    const opacity = Math.max(10, Math.min(100, Number.parseInt(dotOpacity, 10) || 100));
    const x = Math.max(-500, Math.min(500, Number.parseInt(dotOffsetX, 10) || 0));
    const y = Math.max(-500, Math.min(500, Number.parseInt(dotOffsetY, 10) || 0));
    await XRecordNative.setDotSettings(size, opacity, x, y);
    setDotSize(String(size)); setDotOpacity(String(opacity));
    setDotOffsetX(String(x)); setDotOffsetY(String(y));
    setLast("Настройки центральной точки сохранены");
  };

  const field = (label: string, value: string, setter: (v: string) => void, max = 4) => (
    <View style={s.coord}><Text style={s.label}>{label}</Text><TextInput value={value} onChangeText={v => setter(v.replace(/[^0-9-]/g, "").slice(0, max))} keyboardType="numbers-and-punctuation" style={s.input}/></View>
  );

  return (
    <SafeAreaView style={s.root}>
      <StatusBar style="light" />
      <ScrollView contentContainerStyle={s.page}>
        <View style={s.header}><View style={s.logoBox}><Text style={s.logoX}>X</Text></View><View><Text style={s.logo}>XRECORD</Text><Text style={s.sub}>SCREEN CHANGE MONITOR</Text></View><View style={[s.dot,{backgroundColor:started||dotEnabled?"#40D994":"#697386"}]}/></View>

        <View style={s.hero}>
          <Text style={s.kicker}>ДВА НЕЗАВИСИМЫХ ПЕРЕКЛЮЧАТЕЛЯ</Text>
          <Text style={s.title}>Управление режимами</Text>
          <Text style={s.description}>Первая кнопка запускает обнаружение изменений. Вторая отдельно включает небольшую белую точку по центру экрана.</Text>
          <View style={s.modeRow}>
            <TouchableOpacity style={[s.modeButton,{backgroundColor:started?"#D94A52":"#263344"}]} onPress={started?stop:start}>
              <Text style={s.modeIcon}>{started?"Ⅱ":"▶"}</Text><Text style={s.modeText}>{started?"ПАУЗА":"ПЛЕЙ"}</Text>
            </TouchableOpacity>
            <TouchableOpacity style={[s.modeButton,{backgroundColor:dotEnabled?"#D94A52":"#263344"}]} onPress={toggleDot}>
              <Text style={s.modeIcon}>{dotEnabled?"Ⅱ":"▶"}</Text><Text style={s.modeText}>{dotEnabled?"ПАУЗА":"ПЛЕЙ"}</Text>
            </TouchableOpacity>
          </View>
          <View style={s.modeCaptions}><Text style={s.caption}>С ИЗМЕНЕНИЕМ</Text><Text style={s.caption}>ЦЕНТРАЛЬНАЯ ТОЧКА</Text></View>
        </View>

        <Text style={s.section}>РАЗРЕШЕНИЯ ANDROID</Text>
        <View style={s.card}>
          <View style={s.permissionRow}><Text style={s.label}>Поверх других приложений</Text><Text style={[s.badge,{color:overlay?"#58D99A":"#FF8585"}]}>{overlay?"ВКЛЮЧЕНО":"НЕ ВКЛЮЧЕНО"}</Text></View>
          <View style={s.permissionRow}><Text style={s.label}>Специальные возможности</Text><Text style={[s.badge,{color:accessibility?"#58D99A":"#FF8585"}]}>{accessibility?"ВКЛЮЧЕНО":"НЕ ВКЛЮЧЕНО"}</Text></View>
          <Text style={s.note}>Оба разрешения собраны в одном разделе. Android открывает для них отдельные системные страницы.</Text>
          <TouchableOpacity style={s.secondary} onPress={async()=>{if(!overlay) await XRecordNative.requestOverlayPermission(); else await XRecordNative.openAccessibilitySettings();setTimeout(refreshPermissions,1000);}}>
            <Text style={s.secondaryText}>{!overlay?"ВКЛЮЧИТЬ ПОКАЗ ПОВЕРХ ПРИЛОЖЕНИЙ":!accessibility?"ВКЛЮЧИТЬ СПЕЦИАЛЬНЫЕ ВОЗМОЖНОСТИ":"ОТКРЫТЬ НАСТРОЙКИ СПЕЦИАЛЬНЫХ ВОЗМОЖНОСТЕЙ"}</Text>
          </TouchableOpacity>
          <TouchableOpacity style={s.textButton} onPress={refreshPermissions}><Text style={s.textButtonText}>Проверить оба разрешения</Text></TouchableOpacity>
        </View>

        <Text style={s.section}>НАСТРОЙКИ РЕЖИМА «С ИЗМЕНЕНИЕМ»</Text>
        <View style={s.card}>
          <Text style={s.description}>Порог средней разницы цвета между последовательными кадрами. Низкое значение реагирует на небольшие изменения, высокое уменьшает ложные срабатывания.</Text>
          <View style={s.coordRow}>{field("Чувствительность (1–60)",sensitivity,setSensitivity,2)}<TouchableOpacity style={s.apply} onPress={async()=>{const v=Math.max(1,Math.min(60,Number.parseInt(sensitivity,10)||10));await XRecordNative.setSensitivity(v);setSensitivity(String(v));setLast(`Чувствительность: ${v}`);}}><Text style={s.secondaryText}>ПРИМЕНИТЬ</Text></TouchableOpacity></View>
          <Text style={s.note}>Рекомендуемый диапазон: 8–12. Начните с 10 и корректируйте по числу ложных обнаружений.</Text>
        </View>

        <Text style={s.section}>НАСТРОЙКИ ЦЕНТРАЛЬНОЙ ТОЧКИ</Text>
        <View style={s.card}>
          <Text style={s.description}>Белая точка отображается поверх других приложений и не перехватывает касания. Можно настроить её размер, прозрачность и смещение от центра.</Text>
          <View style={s.coordRow}>{field("Размер (2–20 dp)",dotSize,setDotSize,2)}{field("Прозрачность (10–100%)",dotOpacity,setDotOpacity,3)}</View>
          <View style={s.coordRow}>{field("Смещение по X (−500…500)",dotOffsetX,setDotOffsetX,4)}{field("Смещение по Y (−500…500)",dotOffsetY,setDotOffsetY,4)}</View>
          <TouchableOpacity style={s.secondary} onPress={applyDot}><Text style={s.secondaryText}>СОХРАНИТЬ НАСТРОЙКИ ТОЧКИ</Text></TouchableOpacity>
          <Text style={s.note}>X: отрицательное значение — левее центра, положительное — правее. Y: отрицательное — выше, положительное — ниже.</Text>
        </View>

        <Text style={s.section}>ПАРАМЕТРЫ КАСАНИЯ</Text>
        <View style={s.card}>
          <Text style={s.description}>Координаты касания, выполняемого при обнаружении изменения. Используйте только в приложениях, где у вас есть разрешение на автоматизированное управление.</Text>
          <View style={s.coordRow}>{field("Координата X",coordX,setCoordX,5)}{field("Координата Y",coordY,setCoordY,5)}</View>
          <View style={s.coordRow}>{field("Задержка перед касанием (мс)",tapDelay,setTapDelay,4)}<TouchableOpacity style={s.apply} onPress={async()=>{const x=Math.max(0,Number.parseInt(coordX,10)||0),y=Math.max(0,Number.parseInt(coordY,10)||0),d=Math.max(0,Math.min(2000,Number.parseInt(tapDelay,10)||0));await XRecordNative.setTapPoint(x,y);await XRecordNative.setTapDelay(d);setCoordX(String(x));setCoordY(String(y));setTapDelay(String(d));setLast(`Касание: X ${x}, Y ${y}`);}}><Text style={s.secondaryText}>СОХРАНИТЬ</Text></TouchableOpacity></View>
          <TouchableOpacity style={s.secondary} onPress={async()=>{try{await XRecordNative.openPointPicker();}catch(e:any){Alert.alert("Выбор точки",e?.message||"Включите специальные возможности XRecord");}}}><Text style={s.secondaryText}>ВЫБРАТЬ ТОЧКУ НА ЭКРАНЕ</Text></TouchableOpacity>
        </View>

        <Text style={s.section}>СТАТИСТИКА</Text>
        <View style={s.stats}><View style={s.stat}><Text style={s.statNum}>{hits}</Text><Text style={s.statLabel}>ОБНАРУЖЕНИЙ</Text></View><View style={s.stat}><Text style={s.statNum}>{latency===null?"—":`${latency} мс`}</Text><Text style={s.statLabel}>ОБРАБОТКА</Text></View></View>
        <View style={s.card}><Text style={s.label}>Последнее событие</Text><Text style={s.last}>{last}</Text></View>
        <Text style={s.footer}>XRECORD • Режим изменения + центральная точка</Text>
      </ScrollView>
    </SafeAreaView>
  );
}

const s=StyleSheet.create({
 root:{flex:1,backgroundColor:"#090C12"},page:{padding:18,paddingBottom:42},header:{flexDirection:"row",alignItems:"center",gap:12,marginBottom:22,marginTop:8},logoBox:{width:48,height:48,borderRadius:14,backgroundColor:"#E84950",alignItems:"center",justifyContent:"center"},logoX:{fontSize:30,fontWeight:"900",color:"#fff"},logo:{fontSize:22,fontWeight:"900",letterSpacing:2,color:"#fff"},sub:{fontSize:9,color:"#7F8A9C",letterSpacing:1.5,marginTop:3},dot:{marginLeft:"auto",width:10,height:10,borderRadius:10},hero:{backgroundColor:"#171D28",borderRadius:20,padding:19,borderWidth:1,borderColor:"#293241"},kicker:{fontSize:10,color:"#929EAF",fontWeight:"900",letterSpacing:1.4},title:{fontSize:23,color:"#fff",fontWeight:"900",marginTop:14},description:{fontSize:12,lineHeight:19,color:"#AAB4C2",marginTop:9},modeRow:{flexDirection:"row",gap:10,marginTop:18},modeButton:{flex:1,minHeight:58,borderRadius:13,alignItems:"center",justifyContent:"center",flexDirection:"row",gap:10},modeIcon:{fontSize:20,color:"#fff",fontWeight:"900"},modeText:{fontSize:11,color:"#fff",fontWeight:"900",letterSpacing:1},modeCaptions:{flexDirection:"row",gap:10,marginTop:9},caption:{flex:1,textAlign:"center",fontSize:8,color:"#9AA7B8",fontWeight:"900",letterSpacing:.7},section:{fontSize:10,color:"#8995A7",fontWeight:"900",letterSpacing:1.5,marginTop:24,marginBottom:10},card:{backgroundColor:"#151B25",borderRadius:16,borderWidth:1,borderColor:"#293241",padding:16},permissionRow:{flexDirection:"row",justifyContent:"space-between",alignItems:"center",paddingVertical:8},label:{fontSize:12,color:"#F0F3F7",fontWeight:"700"},badge:{fontSize:9,fontWeight:"900"},secondary:{backgroundColor:"#293241",padding:13,borderRadius:10,alignItems:"center",marginTop:12},secondaryText:{color:"#F2F4F7",fontSize:10,fontWeight:"900",letterSpacing:.5},textButton:{alignItems:"center",padding:10,marginTop:3},textButtonText:{color:"#9DAABD",fontSize:11},coordRow:{flexDirection:"row",gap:12,marginTop:14,alignItems:"flex-end"},coord:{flex:1},input:{marginTop:7,backgroundColor:"#252E3B",borderRadius:10,color:"#fff",paddingHorizontal:13,paddingVertical:11,fontSize:15},apply:{backgroundColor:"#293241",padding:15,borderRadius:10,alignItems:"center",justifyContent:"center",minHeight:48},note:{fontSize:10,color:"#8B97A9",lineHeight:16,marginTop:12},stats:{flexDirection:"row",gap:10},stat:{flex:1,backgroundColor:"#171D28",borderRadius:14,padding:16,borderWidth:1,borderColor:"#293241"},statNum:{fontSize:24,color:"#fff",fontWeight:"900"},statLabel:{fontSize:9,color:"#929EAF",fontWeight:"900",marginTop:6},last:{fontSize:12,color:"#B9C4D2",marginTop:8,lineHeight:18},footer:{fontSize:9,color:"#596577",textAlign:"center",marginTop:24}
});
