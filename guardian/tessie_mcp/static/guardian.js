"use strict";

const $ = id => document.getElementById(id);
const $$ = selector => [...document.querySelectorAll(selector)];
const app = {
  health: null,
  vehicles: [],
  vin: null,
  overview: null,
  profile: null,
  trends: null,
  days: 90,
  command: null,
  alertFilter: "recent",
  alertQuery: "",
  disconnectArmed: false,
  language: "es",
};

const localeFormats = {es: window.guardianTraduce ? "en-GB" : "es-ES", ca:"ca-ES", eu:"eu-ES", gl:"gl-ES", en:"en-GB"};
// Guardián se ofrece actualmente en castellano. Los textos técnicos originales
// de Tessie se conservan como referencia, pero la interfaz no mezcla idiomas.
const AVAILABLE_LANGUAGES = new Set(["es"]);
const translations = {
  es: {brand:"INTELIGENCIA DEL VEHÍCULO", language:"Idioma de la aplicación", themeLight:"Tema claro", themeDark:"Tema oscuro", useLight:"Usar fondo claro", useDark:"Usar fondo oscuro", refresh:"Actualizar", connect:"Conectar coche real", connected:"Coche real conectado", real:"Coche real", demo:"Demostración", disconnected:"Desconectado", simulation:"Estás viendo una simulación segura.", simulationHelp:"Explora toda la aplicación; ninguna acción llegará a un vehículo.", sections:["AHORA","DIAGNÓSTICO","ENERGÍA","VEHÍCULO"], views:{resumen:"Resumen",salud:"Salud y alertas",historial:"Tendencias",carga:"Carga",reposo:"Inactividad",controles:"Mandos",cobertura:"Compatibilidad"}},
  ca: {brand:"INTEL·LIGÈNCIA DEL VEHICLE", language:"Idioma de l'aplicació", themeLight:"Tema clar", themeDark:"Tema fosc", useLight:"Utilitza fons clar", useDark:"Utilitza fons fosc", refresh:"Actualitza", connect:"Connecta el cotxe real", connected:"Cotxe real connectat", real:"Cotxe real", demo:"Demostració", disconnected:"Desconnectat", simulation:"Esteu veient una simulació segura.", simulationHelp:"Exploreu l'aplicació; cap acció arribarà al vehicle.", sections:["ARA","DIAGNÒSTIC","ENERGIA","VEHICLE"], views:{resumen:"Resum",salud:"Salut i alertes",historial:"Tendències",carga:"Càrrega",reposo:"Repòs",controles:"Comandaments",cobertura:"Compatibilitat"}},
  eu: {brand:"IBILGAILUAREN ADIMENA", language:"Aplikazioaren hizkuntza", themeLight:"Gai argia", themeDark:"Gai iluna", useLight:"Erabili atzeko plano argia", useDark:"Erabili atzeko plano iluna", refresh:"Eguneratu", connect:"Konektatu benetako autoa", connected:"Benetako autoa konektatuta", real:"Benetako autoa", demo:"Demostrazioa", disconnected:"Deskonektatuta", simulation:"Simulazio segurua ikusten ari zara.", simulationHelp:"Arakatu aplikazioa; ekintzarik ez da ibilgailura iritsiko.", sections:["ORAIN","DIAGNOSTIKOA","ENERGIA","IBILGAILUA"], views:{resumen:"Laburpena",salud:"Osasuna eta alertak",historial:"Joerak",carga:"Karga",reposo:"Atsedena",controles:"Aginteak",cobertura:"Bateragarritasuna"}},
  gl: {brand:"INTELIXENCIA DO VEHÍCULO", language:"Idioma da aplicación", themeLight:"Tema claro", themeDark:"Tema escuro", useLight:"Usar fondo claro", useDark:"Usar fondo escuro", refresh:"Actualizar", connect:"Conectar o coche real", connected:"Coche real conectado", real:"Coche real", demo:"Demostración", disconnected:"Desconectado", simulation:"Estás vendo unha simulación segura.", simulationHelp:"Explora a aplicación; ningunha acción chegará ao vehículo.", sections:["AGORA","DIAGNÓSTICO","ENERXÍA","VEHÍCULO"], views:{resumen:"Resumo",salud:"Saúde e alertas",historial:"Tendencias",carga:"Carga",reposo:"Repouso",controles:"Mandos",cobertura:"Compatibilidade"}},
  en: {brand:"VEHICLE INTELLIGENCE", language:"Application language", themeLight:"Light theme", themeDark:"Dark theme", useLight:"Use light background", useDark:"Use dark background", refresh:"Refresh", connect:"Connect real car", connected:"Real car connected", real:"Real car", demo:"Demo", disconnected:"Disconnected", simulation:"You are viewing a safe simulation.", simulationHelp:"Explore the app; no action will reach a vehicle.", sections:["NOW","DIAGNOSTICS","ENERGY","VEHICLE"], views:{resumen:"Overview",salud:"Health & alerts",historial:"Trends",carga:"Charging",reposo:"Idle",controles:"Controls",cobertura:"Compatibility"}},
};

/* Textos que se generan al recibir una lectura. Los valores, códigos y textos
   procedentes de Tessie no pasan por aquí: se conservan literalmente. */
const dynamicTranslations = {
  es: {watch:"Hay algo que vigilar.", critical:"Atención necesaria.", clear:"Sin señales críticas.", rangeMissing:"Sin lectura de autonomía", rangeFull:"km normalizados al 100 %", available:"Disponible", charging:"Cargando", on:"Encendido", off:"Apagado", idle:"En reposo", protected:"Protegido", open:"Abierto", noData:"Sin dato", locked:"Vehículo bloqueado", unlocked:"Vehículo desbloqueado", unpublished:"Estado no publicado", interior:"interior", exterior:"exterior", battery:"BATERÍA", climate:"CLIMA", security:"SEGURIDAD", status:"Estado", vehicle:"Vehículo", explanatory:"DIAGNÓSTICO EXPLICABLE", explainedInference:"INFERENCIA EXPLICADA", evidence:"Lo importante, con sus pruebas", openReport:"Abrir informe", normalized:"AUTONOMÍA NORMALIZADA", realEfficiency:"EFICIENCIA REAL"},
  ca: {watch:"Hi ha alguna cosa a vigilar.", critical:"Cal atenció.", clear:"No hi ha senyals crítics.", rangeMissing:"Sense lectura d'autonomia", rangeFull:"km normalitzats al 100 %", available:"Disponible", charging:"Carregant", on:"Engegat", off:"Apagat", idle:"En repòs", protected:"Protegit", open:"Obert", noData:"Sense dades", locked:"Vehicle bloquejat", unlocked:"Vehicle desbloquejat", unpublished:"Estat no publicat", interior:"interior", exterior:"exterior", battery:"BATERIA", climate:"CLIMA", security:"SEGURETAT", status:"Estat", vehicle:"Vehicle", explanatory:"DIAGNÒSTIC EXPLICABLE", explainedInference:"INFERÈNCIA EXPLICADA", evidence:"L'important, amb les seves proves", openReport:"Obre l'informe", normalized:"AUTONOMIA NORMALITZADA", realEfficiency:"EFICIÈNCIA REAL"},
  eu: {watch:"Zerbait zaindu behar da.", critical:"Arreta behar da.", clear:"Ez dago seinale kritikorik.", rangeMissing:"Ez dago autonomiaren irakurketarik", rangeFull:"km % 100era normalizatuta", available:"Erabilgarri", charging:"Kargatzen", on:"Piztuta", off:"Itzalita", idle:"Atsedenean", protected:"Babestuta", open:"Irekita", noData:"Daturik ez", locked:"Ibilgailua blokeatuta", unlocked:"Ibilgailua desblokeatuta", unpublished:"Argitaratu gabeko egoera", interior:"barrualdea", exterior:"kanpoaldea", battery:"BATERIA", climate:"KLIMA", security:"SEGURTASUNA", status:"Egoera", vehicle:"Ibilgailua", explanatory:"DIAGNOSTIKO AZALGARRIA", explainedInference:"AZALDUTAKO INFERENTZIA", evidence:"Garrantzitsuena, bere frogekin", openReport:"Ireki txostena", normalized:"AUTONOMIA NORMALIZATUA", realEfficiency:"BENETAKO ERAGINKORTASUNA"},
  gl: {watch:"Hai algo que vixiar.", critical:"Requírese atención.", clear:"Non hai sinais críticos.", rangeMissing:"Sen lectura de autonomía", rangeFull:"km normalizados ao 100 %", available:"Dispoñible", charging:"Cargando", on:"Activado", off:"Apagado", idle:"En repouso", protected:"Protexido", open:"Aberto", noData:"Sen datos", locked:"Vehículo bloqueado", unlocked:"Vehículo desbloqueado", unpublished:"Estado non publicado", interior:"interior", exterior:"exterior", battery:"BATERÍA", climate:"CLIMA", security:"SEGURIDADE", status:"Estado", vehicle:"Vehículo", explanatory:"DIAGNÓSTICO EXPLICABLE", explainedInference:"INFERENCIA EXPLICADA", evidence:"O importante, coas súas probas", openReport:"Abrir informe", normalized:"AUTONOMÍA NORMALIZADA", realEfficiency:"EFICIENCIA REAL"},
  en: {watch:"Something needs attention.", critical:"Attention required.", clear:"No critical signals.", rangeMissing:"No range reading", rangeFull:"km normalised to 100%", available:"Available", charging:"Charging", on:"On", off:"Off", idle:"Idle", protected:"Protected", open:"Open", noData:"No data", locked:"Vehicle locked", unlocked:"Vehicle unlocked", unpublished:"State not published", interior:"inside", exterior:"outside", battery:"BATTERY", climate:"CLIMATE", security:"SECURITY", status:"Status", vehicle:"Vehicle", explanatory:"EXPLAINABLE DIAGNOSTICS", explainedInference:"EXPLAINED INFERENCE", evidence:"What matters, with the evidence", openReport:"Open report", normalized:"NORMALISED RANGE", realEfficiency:"REAL EFFICIENCY"},
};

function d(key, fallback = "") { return dynamicTranslations[app.language]?.[key] || fallback; }

/* Frases de la interfaz (no datos del coche). Se aplica a cada página tras
   renderizarla, de modo que los paneles que aparecen dinámicamente también
   respeten el idioma seleccionado. */
const staticPhrases = {
  ca: {"Un diagnóstico que enseña sus cartas.":"Un diagnòstic que mostra les seves cartes.","La película completa.":"La pel·lícula completa.","Sesiones con contexto.":"Sessions amb context.","Qué ocurre cuando no conduces.":"Què passa quan no condueixes.","Control, con el riesgo a la vista.":"Control, amb el risc a la vista.","Lo que sabemos y lo que no.":"El que sabem i el que no.","Diagnóstico por subsistemas":"Diagnòstic per subsistemes","Historia de mantenimiento":"Història de manteniment","No son averías activas.":"No són avaries actives.","Cada punto, en números":"Cada punt, en xifres","Descargar informe PDF":"Descarrega l'informe PDF","Exportar CSV":"Exporta CSV","Historial de mandos":"Historial de comandaments","Conectar tu Tesla":"Connecta el teu Tesla","Validar y conectar":"Valida i connecta","Cancelar":"Cancel·la","Enviar al vehículo":"Envia al vehicle","Recientes":"Recents","Con impacto":"Amb impacte","Recurrentes":"Recurrents","Históricas":"Històriques","Todas":"Totes","Buscar código o texto":"Cerca codi o text","Compatibilidad honesta":"Compatibilitat honesta","SOLO LECTURA":"NOMÉS LECTURA"},
  eu: {"Un diagnóstico que enseña sus cartas.":"Bere kartak erakusten dituen diagnostikoa.","La película completa.":"Film osoa.","Sesiones con contexto.":"Testuingurudun saioak.","Qué ocurre cuando no conduces.":"Gidatzen ez duzunean gertatzen dena.","Control, con el riesgo a la vista.":"Kontrola, arriskua bistatik galdu gabe.","Lo que sabemos y lo que no.":"Dakiguna eta ez dakiguna.","Diagnóstico por subsistemas":"Azpisistemen araberako diagnostikoa","Historia de mantenimiento":"Mantentze-historia","No son averías activas.":"Ez dira matxura aktiboak.","Cada punto, en números":"Puntu bakoitza, zenbakitan","Descargar informe PDF":"Deskargatu PDF txostena","Exportar CSV":"Esportatu CSV","Historial de mandos":"Aginteen historia","Conectar tu Tesla":"Konektatu zure Tesla","Validar y conectar":"Balioztatu eta konektatu","Cancelar":"Utzi","Enviar al vehículo":"Bidali ibilgailura","Recientes":"Berrikiak","Con impacto":"Eraginarekin","Recurrentes":"Errepikakorrak","Históricas":"Historikoak","Todas":"Guztiak","Buscar código o texto":"Bilatu kodea edo testua","Compatibilidad honesta":"Bateragarritasun zintzoa","SOLO LECTURA":"IRAKURKETA BAKARRIK"},
  gl: {"Un diagnóstico que enseña sus cartas.":"Un diagnóstico que mostra as súas cartas.","La película completa.":"A película completa.","Sesiones con contexto.":"Sesións con contexto.","Qué ocurre cuando no conduces.":"Que ocorre cando non conduces.","Control, con el riesgo a la vista.":"Control, co risco á vista.","Lo que sabemos y lo que no.":"O que sabemos e o que non.","Diagnóstico por subsistemas":"Diagnóstico por subsistemas","Historia de mantenimiento":"Historia de mantemento","No son averías activas.":"Non son avarías activas.","Cada punto, en números":"Cada punto, en números","Descargar informe PDF":"Descargar informe PDF","Exportar CSV":"Exportar CSV","Historial de mandos":"Historial de mandos","Conectar tu Tesla":"Conecta o teu Tesla","Validar y conectar":"Validar e conectar","Cancelar":"Cancelar","Enviar al vehículo":"Enviar ao vehículo","Recientes":"Recentes","Con impacto":"Con impacto","Recurrentes":"Recorrentes","Históricas":"Históricas","Todas":"Todas","Buscar código o texto":"Buscar código ou texto","Compatibilidad honesta":"Compatibilidade honesta","SOLO LECTURA":"SÓ LECTURA"},
  en: {"Un diagnóstico que enseña sus cartas.":"A diagnostic that shows its evidence.","La película completa.":"The full picture.","Sesiones con contexto.":"Sessions with context.","Qué ocurre cuando no conduces.":"What happens while you are not driving.","Control, con el riesgo a la vista.":"Control, with risk in view.","Lo que sabemos y lo que no.":"What we know, and what we do not.","Diagnóstico por subsistemas":"Subsystem diagnostics","Historia de mantenimiento":"Maintenance history","No son averías activas.":"These are not active faults.","Cada punto, en números":"Every point, in numbers","Descargar informe PDF":"Download PDF report","Exportar CSV":"Export CSV","Historial de mandos":"Control history","Conectar tu Tesla":"Connect your Tesla","Validar y conectar":"Validate and connect","Cancelar":"Cancel","Enviar al vehículo":"Send to vehicle","Recientes":"Recent","Con impacto":"With impact","Recurrentes":"Recurring","Históricas":"Historical","Todas":"All","Buscar código o texto":"Search code or text","Compatibilidad honesta":"Honest compatibility","SOLO LECTURA":"READ ONLY"},
};
const sourceText = new WeakMap();
Object.assign(staticPhrases.ca, {"No hay una cifra mágica: cada resultado conserva su dato, su interpretación y su incertidumbre.":"No hi ha cap xifra màgica: cada resultat conserva la dada, la interpretació i la incertesa.","Valores exactos y condiciones sincronizadas, no una línea decorativa.":"Valors exactes i condicions sincronitzades, no una línia decorativa.","Energía, duración y estado de carga sin convertir hábitos aislados en diagnósticos.":"Energia, durada i estat de càrrega sense convertir hàbits aïllats en diagnòstics.","Cada periodo conserva duración, pérdida de batería y cargas auxiliares. Lo atípico se compara contra tu propio coche, no contra un límite inventado.":"Cada període conserva durada, pèrdua de bateria i càrregues auxiliars. Allò atípic es compara amb el teu propi cotxe, no amb un límit inventat.","Las funciones incompatibles desaparecen; las no confirmadas pueden probarse bajo tu responsabilidad y siempre exigen confirmación literal.":"Les funcions incompatibles desapareixen; les no confirmades es poden provar sota la teva responsabilitat i sempre exigeixen confirmació literal.","Esta pantalla conserva las limitaciones que ocultamos del tablero para mantenerlo limpio.":"Aquesta pantalla conserva les limitacions que amaguem del tauler per mantenir-lo net.","SALUD DEL VEHÍCULO":"SALUT DEL VEHICLE","HISTORIAL PROPIO":"HISTORIAL PROPI","CARGA":"CÀRREGA","CENTRO DE CONTROLES":"CENTRE DE CONTROLS","COMPATIBILIDAD Y COBERTURA":"COMPATIBILITAT I COBERTURA"});
Object.assign(staticPhrases.eu, {"No hay una cifra mágica: cada resultado conserva su dato, su interpretación y su incertidumbre.":"Ez dago zenbaki magikorik: emaitza bakoitzak bere datua, interpretazioa eta ziurgabetasuna gordetzen ditu.","Valores exactos y condiciones sincronizadas, no una línea decorativa.":"Balio zehatzak eta baldintza sinkronizatuak, ez lerro apaingarri bat.","Energía, duración y estado de carga sin convertir hábitos aislados en diagnósticos.":"Energia, iraupena eta karga-egoera, ohitura bakartuak diagnostiko bihurtu gabe.","Cada periodo conserva duración, pérdida de batería y cargas auxiliares. Lo atípico se compara contra tu propio coche, no contra un límite inventado.":"Aldi bakoitzak iraupena, bateriaren galera eta karga osagarriak gordetzen ditu. Ezohikoa zure autoarekin alderatzen da, ez asmatutako muga batekin.","Las funciones incompatibles desaparecen; las no confirmadas pueden probarse bajo tu responsabilidad y siempre exigen confirmación literal.":"Bateragarriak ez diren funtzioak desagertzen dira; baieztatu gabeak zure ardurapean proba daitezke eta beti berrespen literala eskatzen dute.","Esta pantalla conserva las limitaciones que ocultamos del tablero para mantenerlo limpio.":"Pantaila honek taula garbi mantentzeko ezkutatzen ditugun mugak gordetzen ditu.","SALUD DEL VEHÍCULO":"IBILGAILUAREN OSASUNA","HISTORIAL PROPIO":"HISTORIAL PROPIOA","CARGA":"KARGA","CENTRO DE CONTROLES":"AGINTEEN ZENTROA","COMPATIBILIDAD Y COBERTURA":"BATERAGARRITASUNA ETA ESTALDURA"});
Object.assign(staticPhrases.gl, {"No hay una cifra mágica: cada resultado conserva su dato, su interpretación y su incertidumbre.":"Non hai unha cifra máxica: cada resultado conserva o seu dato, a interpretación e a incerteza.","Valores exactos y condiciones sincronizadas, no una línea decorativa.":"Valores exactos e condicións sincronizadas, non unha liña decorativa.","Energía, duración y estado de carga sin convertir hábitos aislados en diagnósticos.":"Enerxía, duración e estado de carga sen converter hábitos illados en diagnósticos.","Cada periodo conserva duración, pérdida de batería y cargas auxiliares. Lo atípico se compara contra tu propio coche, no contra un límite inventado.":"Cada período conserva duración, perda de batería e cargas auxiliares. O atípico compárase co teu propio coche, non cun límite inventado.","Las funciones incompatibles desaparecen; las no confirmadas pueden probarse bajo tu responsabilidad y siempre exigen confirmación literal.":"As funcións incompatibles desaparecen; as non confirmadas poden probarse baixo a túa responsabilidade e sempre esixen confirmación literal.","Esta pantalla conserva las limitaciones que ocultamos del tablero para mantenerlo limpio.":"Esta pantalla conserva as limitacións que ocultamos do taboleiro para mantelo limpo.","SALUD DEL VEHÍCULO":"SAÚDE DO VEHÍCULO","HISTORIAL PROPIO":"HISTORIAL PROPIO","CENTRO DE CONTROLES":"CENTRO DE CONTROLES","COMPATIBILIDAD Y COBERTURA":"COMPATIBILIDADE E COBERTURA"});
Object.assign(staticPhrases.en, {"No hay una cifra mágica: cada resultado conserva su dato, su interpretación y su incertidumbre.":"There is no magic number: every result keeps its data, interpretation and uncertainty.","Valores exactos y condiciones sincronizadas, no una línea decorativa.":"Exact values and synchronised conditions, not a decorative line.","Energía, duración y estado de carga sin convertir hábitos aislados en diagnósticos.":"Energy, duration and charging state without turning isolated habits into diagnoses.","Cada periodo conserva duración, pérdida de batería y cargas auxiliares. Lo atípico se compara contra tu propio coche, no contra un límite inventado.":"Each period keeps its duration, battery loss and auxiliary loads. The unusual is compared with your own car, not an invented limit.","Las funciones incompatibles desaparecen; las no confirmadas pueden probarse bajo tu responsabilidad y siempre exigen confirmación literal.":"Incompatible functions disappear; unconfirmed ones may be tested at your own risk and always require literal confirmation.","Esta pantalla conserva las limitaciones que ocultamos del tablero para mantenerlo limpio.":"This screen preserves the limitations hidden from the dashboard to keep it clean.","SALUD DEL VEHÍCULO":"VEHICLE HEALTH","HISTORIAL PROPIO":"OWN HISTORY","CARGA":"CHARGING","CENTRO DE CONTROLES":"CONTROL CENTRE","COMPATIBILIDAD Y COBERTURA":"COMPATIBILITY & COVERAGE"});
const commonSource = ["Subsistemas, tendencias y alertas","nivel global","LECTURA ACTUAL","Esperando datos","Conecta o actualiza el vehículo para iniciar el análisis.","Hecho","Inferencia","No disponible","Comprobaciones respaldadas por señales disponibles.","Ver compatibilidad →","MAPA DEL VEHÍCULO","Una vista separada para cada familia: qué se observa, qué se infiere y qué queda fuera del alcance remoto.","ALERTAS Y REPARACIONES","Las atenciones confirmadas por ti se distinguen de las desapariciones inferidas.","HISTORIAL DE ALERTAS","Agrupando códigos, fechas y recurrencia…","Resolución prudente","REGISTROS","CÓDIGOS","actividad reciente","Preparando el historial…"];
const commonLocalized = {
  ca:["Subsistemes, tendències i alertes","nivell global","LECTURA ACTUAL","Esperant dades","Connecta o actualitza el vehicle per iniciar l'anàlisi.","Fet","Inferència","No disponible","Comprovacions recolzades per senyals disponibles.","Veure compatibilitat →","MAPA DEL VEHICLE","Una vista separada per a cada família: què s'observa, què s'infereix i què queda fora de l'abast remot.","ALERTES I REPARACIONS","Les atencions confirmades per tu es distingeixen de les desaparicions inferides.","HISTORIAL D'ALERTES","Agrupant codis, dates i recurrència…","Resolució prudent","REGISTRES","CODIS","activitat recent","Preparant l'historial…"],
  eu:["Azpisistemak, joerak eta alertak","maila globala","UNEKO IRAKURKETA","Datuen zain","Konektatu edo eguneratu ibilgailua azterketa hasteko.","Gertakaria","Inferentzia","Ez dago erabilgarri","Seinale erabilgarriek babestutako egiaztapenak.","Ikusi bateragarritasuna →","IBILGAILUAREN MAPA","Familia bakoitzerako ikuspegi bereizia: zer behatzen den, zer ondorioztatzen den eta urruneko irismenetik kanpo geratzen dena.","ALERTAK ETA KONPONKETAK","Zuk baieztatutako arretak ondorioztatutako desagerpenetatik bereizten dira.","ALERTEN HISTORIA","Kodeak, datak eta errepikapena multzokatzen…","Ebazpen zuhurra","ERREGISTROAK","KODEAK","azken jarduera","Historia prestatzen…"],
  gl:["Subsistemas, tendencias e alertas","nivel global","LECTURA ACTUAL","Agardando datos","Conecta ou actualiza o vehículo para iniciar a análise.","Feito","Inferencia","Non dispoñible","Comprobacións respaldadas por sinais dispoñibles.","Ver compatibilidade →","MAPA DO VEHÍCULO","Unha vista separada para cada familia: que se observa, que se infire e que queda fóra do alcance remoto.","ALERTAS E REPARACIÓNS","As atencións confirmadas por ti distínguense das desaparicións inferidas.","HISTORIAL DE ALERTAS","Agrupando códigos, datas e recorrencia…","Resolución prudente","REXISTROS","CÓDIGOS","actividade recente","Preparando o historial…"],
  en:["Subsystems, trends and alerts","overall level","CURRENT READING","Waiting for data","Connect or refresh the vehicle to start the analysis.","Fact","Inference","Unavailable","Checks supported by available signals.","View compatibility →","VEHICLE MAP","A separate view for each family: what is observed, inferred and outside remote reach.","ALERTS & REPAIRS","Items confirmed by you are distinguished from inferred disappearances.","ALERT HISTORY","Grouping codes, dates and recurrence…","Cautious resolution","RECORDS","CODES","recent activity","Preparing history…"],
};
Object.entries(commonLocalized).forEach(([language, values]) => Object.assign(staticPhrases[language], Object.fromEntries(commonSource.map((source, index) => [source, values[index]]))));
Object.assign(staticPhrases.ca,{"INACTIVIDAD Y CONSUMO EN REPOSO":"INACTIVITAT I CONSUM EN REPÒS","AUTONOMÍA ESTIMADA A CARGA COMPLETA":"AUTONOMIA ESTIMADA A CÀRREGA COMPLETA","ESTADO ACTUAL":"ESTAT ACTUAL","PERIODO SELECCIONADO":"PERÍODE SELECCIONAT","30 días":"30 dies","90 días":"90 dies","1 año":"1 any","0 viajes":"0 viatges","0 sesiones":"0 sessions"});
Object.assign(staticPhrases.ca,{
  "Conociendo el coche.":"Coneixent el cotxe.",
  "Guardián está reuniendo las señales disponibles y separando hechos, inferencias y ausencias.":"Guardián està reunint els senyals disponibles i separant fets, inferències i absències.",
  "Solo datos remotos disponibles":"Només dades remotes disponibles",
  "Esperando":"Esperant",
  "Esperando una lectura válida":"Esperant una lectura vàlida",
  "Límite":"Límit",
  "Salud Tessie/BMS":"Salut Tessie/BMS",
  "Esperando estado":"Esperant l'estat",
  "Sin tendencia":"Sense tendència",
  "Normalizada al 100 % de batería; las muestras comparables se distinguen de las contextuales.":"Normalitzada al 100 % de bateria; les mostres comparables es distingeixen de les contextuals.",
  "Autonomía":"Autonomia",
  "Ajustada":"Ajustada",
  "Temperatura":"Temperatura",
  "0 muestras":"0 mostres",
  "Cada punto es un viaje; selecciónalo para ver temperatura, velocidad y energía.":"Cada punt és un viatge; selecciona'l per veure temperatura, velocitat i energia.",
  "SALUD DE BATERÍA · TESSIE/BMS":"SALUT DE LA BATERIA · TESSIE/BMS",
  "La estimación y sus límites":"L'estimació i els seus límits",
  "Estos valores proceden del sistema de gestión de la batería; no son una medición física independiente del pack.":"Aquests valors procedeixen del sistema de gestió de la bateria; no són un mesurament físic independent del paquet.",
  "Creando histórico":"Creant historial",
  "SALUD CALCULADA":"SALUT CALCULADA",
  "DEGRADACIÓN":"DEGRADACIÓ",
  "CAPACIDAD BMS":"CAPACITAT BMS",
  "estimación":"estimació",
  "AUTONOMÍA MÁXIMA":"AUTONOMIA MÀXIMA",
  "calculada":"calculada",
  "Reuniendo muestras comparables":"Reunint mostres comparables",
  "Las variaciones aisladas pueden deberse a temperatura, calibración, firmware o historial de carga.":"Les variacions aïllades poden deure's a temperatura, calibratge, firmware o historial de càrrega.",
  "0 eventos":"0 esdeveniments",
  "Aún no hay eventos para ordenar.":"Encara no hi ha esdeveniments per ordenar.",
  "Sin repetición no significa confirmada como resuelta":"Sense repetició no vol dir confirmada com a resolta",
  "ocurrencias históricas":"ocurrències històriques",
  "problemas o contextos distintos":"problemes o contextos diferents",
  "actividad reciente":"activitat recent",
  "no implica que sigan activos":"no implica que continuïn actius",
  "Aún no hay suficientes muestras comparables.":"Encara no hi ha prou mostres comparables.",
  "Muestras comparables":"Mostres comparables",
  "SOC ≥ 70 %, aparcado y consumo bajo":"SOC ≥ 70 %, aparcat i consum baix",
  "Autonomía normalizada":"Autonomia normalitzada",
  "Ajustada a temperatura de referencia":"Ajustada a la temperatura de referència",
  "Temperatura exterior":"Temperatura exterior",
  "Muestra contextual":"Mostra contextual",
  "PUNTO SELECCIONADO":"PUNT SELECCIONAT",
  "Selecciona una medición":"Selecciona un mesurament",
  "Verás el valor exacto, temperatura, SOC y estado del coche.":"Veuràs el valor exacte, la temperatura, el SOC i l'estat del cotxe.",
  "RELACIÓN CON TEMPERATURA":"RELACIÓ AMB LA TEMPERATURA",
  "Aún sin calcular":"Encara sense calcular",
  "Se necesitan al menos cinco muestras comparables con temperatura.":"Calen almenys cinc mostres comparables amb temperatura.",
  "CALIDAD DE LA TENDENCIA":"QUALITAT DE LA TENDÈNCIA",
  "Guardián no mezclará condiciones incompatibles para diagnosticar degradación.":"Guardián no barrejarà condicions incompatibles per diagnosticar degradació.",
  "DATOS VISIBLES":"DADES VISIBLES",
  "Fecha":"Data",
  "Uso diagnóstico":"Ús diagnòstic",
  "TRANSFERENCIA TÍPICA":"TRANSFERÈNCIA TÍPICA",
  "mediana de energía añadida/usada":"mediana d'energia afegida/utilitzada",
  "DIFERENCIA ENERGÉTICA":"DIFERÈNCIA ENERGÈTICA",
  "acumulada en el periodo":"acumulada en el període",
  "ATÍPICAS":"ATÍPIQUES",
  "frente al mismo tipo de punto":"davant del mateix tipus de punt",
  "COMPARABLES":"COMPARABLES",
  "sesiones completas / totales":"sessions completes / totals",
  "Preparando comparación":"Preparant la comparació",
  "No se asignará una avería a partir de una carga aislada.":"No s'assignarà una avaria a partir d'una càrrega aïllada.",
  "SESIONES":"SESSIONS",
  "sin comparar":"sense comparar",
  "REPOSO ANALIZADO":"REPÒS ANALITZAT",
  "horas registradas":"hores registrades",
  "PÉRDIDA TÍPICA":"PÈRDUA TÍPICA",
  "mediana por 24 h comparables":"mediana per 24 h comparables",
  "frente al historial propio":"davant de l'historial propi",
  "No se asignará una avería a partir de un reposo aislado.":"No s'assignarà una avaria a partir d'un repòs aïllat.",
  "Preparando periodos de inactividad…":"Preparant períodes d'inactivitat…",
  "TRAZABILIDAD LOCAL":"TRAÇABILITAT LOCAL",
  "Registra intentos, bloqueos y órdenes aceptadas sin guardar confirmaciones, PIN, destinos ni coordenadas.":"Registra intents, bloquejos i ordres acceptades sense desar confirmacions, PIN, destinacions ni coordenades.",
  "Todavía no se ha intentado ningún mando.":"Encara no s'ha intentat cap comandament.",
  "CONFIRMADAS":"CONFIRMADES",
  "Funciones respaldadas por campos del vehículo.":"Funcions recolzades per camps del vehicle.",
  "NO COMPATIBLES":"NO COMPATIBLES",
  "Se eliminan del resto de la aplicación.":"S'eliminen de la resta de l'aplicació.",
  "SIN DETERMINAR":"SENSE DETERMINAR",
  "No se confunden con un estado normal.":"No es confonen amb un estat normal."
});
Object.assign(staticPhrases.eu,{"INACTIVIDAD Y CONSUMO EN REPOSO":"INAKTIBITATEA ETA ATSEDENEKO KONTSUMOA","AUTONOMÍA ESTIMADA A CARGA COMPLETA":"KARGA OSOKO AUTONOMIA ESTIMATUA","ESTADO ACTUAL":"UNEKO EGOERA","PERIODO SELECCIONADO":"HAUTATUTAKO ALDIA","30 días":"30 egun","90 días":"90 egun","1 año":"urte 1","0 viajes":"0 bidaia","0 sesiones":"0 saio"});
Object.assign(staticPhrases.gl,{"INACTIVIDAD Y CONSUMO EN REPOSO":"INACTIVIDADE E CONSUMO EN REPOUSO","AUTONOMÍA ESTIMADA A CARGA COMPLETA":"AUTONOMÍA ESTIMADA A CARGA COMPLETA","ESTADO ACTUAL":"ESTADO ACTUAL","PERIODO SELECCIONADO":"PERÍODO SELECCIONADO","30 días":"30 días","90 días":"90 días","1 año":"1 ano","0 viajes":"0 viaxes","0 sesiones":"0 sesións"});
Object.assign(staticPhrases.en,{"INACTIVIDAD Y CONSUMO EN REPOSO":"IDLE TIME & STANDBY CONSUMPTION","AUTONOMÍA ESTIMADA A CARGA COMPLETA":"ESTIMATED FULL-CHARGE RANGE","ESTADO ACTUAL":"CURRENT STATE","PERIODO SELECCIONADO":"SELECTED PERIOD","30 días":"30 days","90 días":"90 days","1 año":"1 year","0 viajes":"0 trips","0 sesiones":"0 sessions"});
function translateInterfaceText(root = document) {
  const dictionary = staticPhrases[app.language];
  if (!dictionary) return;
  const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
  let node;
  while ((node = walker.nextNode())) {
    if (["SCRIPT", "STYLE", "OPTION"].includes(node.parentElement?.tagName)) continue;
    const source = sourceText.get(node) ?? node.nodeValue;
    sourceText.set(node, source);
    const trimmed = source.trim();
    const translated = dictionary[trimmed];
    if (translated) node.nodeValue = source.replace(trimmed, translated);
  }
}

function t(key, fallback = "") {
  const value = key.split(".").reduce((part, segment) => part?.[segment], translations[app.language] || translations.es);
  return value ?? fallback;
}

function applyFixedLocale() {
  document.documentElement.lang = window.guardianTraduce ? "en" : app.language;   // idioma-en.js traduce por encima
  const select = $("language-select");
  if (select) { select.value = app.language; select.title = t("language"); }
  const brand = document.querySelector(".brand small");
  if (brand) brand.textContent = t("brand");
  $$(".nav-section-label").forEach((element, index) => { element.textContent = t("sections", [])[index] || element.textContent; });
  $$("[data-view-target]").forEach(element => {
    const view = element.dataset.viewTarget;
    const label = t(`views.${view}`);
    const text = element.querySelector("span:nth-child(2)");
    if (label && text) text.textContent = label;
  });
  const refresh = $("refresh-button");
  if (refresh) { refresh.title = t("refresh"); refresh.querySelector("span:last-child").textContent = t("refresh"); }
  const notice = $("mode-notice");
  if (notice?.classList.contains("demo-notice")) notice.querySelector("p").innerHTML = `<b>${esc(t("simulation"))}</b><span>${esc(t("simulationHelp"))}</span>`;
  setTheme(document.documentElement.dataset.theme === "light" ? "light" : "dark");
  document.querySelectorAll(".card-head > span").forEach((element, index) => { element.textContent = [d("battery"), d("climate"), d("security")][index] || element.textContent; });
  const primary = document.querySelector(".battery-primary > span"); if (primary) primary.textContent = app.language === "en" ? "range at current SOC" : app.language === "ca" ? "autonomia al SOC actual" : app.language === "eu" ? "uneko SOCeko autonomia" : app.language === "gl" ? "autonomía co SOC actual" : "autonomía al SOC actual";
  const labelsBySelector = {".temperature-pair > div:first-child span":"interior", ".temperature-pair > div:last-child span":"exterior", ".climate-card .context-row > span":"status", ".security-card .context-row > span":"vehicle", ".section-heading .eyebrow":"explanatory", ".section-heading h2":"evidence", ".section-heading .text-button":"openReport"};
  Object.entries(labelsBySelector).forEach(([selector, key]) => document.querySelectorAll(selector).forEach(element => { element.textContent = d(key, element.textContent); }));
  document.querySelectorAll(".chart-card-head .eyebrow").forEach((element, index) => { element.textContent = index === 0 ? d("normalized", element.textContent) : d("realEfficiency", element.textContent); });
  translateInterfaceText();
}

function setLanguage(language) {
  app.language = AVAILABLE_LANGUAGES.has(language) ? language : "es";
  try { localStorage.setItem("guardian-language", app.language); } catch (_) { /* La preferencia no es esencial. */ }
  applyFixedLocale();
  if (app.health) setModeUI();
  const view = location.hash.slice(1) || "resumen";
  if (translations[app.language].views[view]) showView(view);
}

function restoreLanguage() {
  try { const saved = localStorage.getItem("guardian-language"); app.language = AVAILABLE_LANGUAGES.has(saved) ? saved : "es"; }
  catch (_) { app.language = "es"; }
  applyFixedLocale();
}

function esc(value) {
  return String(value ?? "").replace(/[&<>'"]/g, char => ({"&":"&amp;","<":"&lt;",">":"&gt;","'":"&#39;",'"':"&quot;"})[char]);
}

function number(value, digits = 0) {
  const parsed = Number(value);
  return Number.isFinite(parsed) ? parsed.toLocaleString(localeFormats[app.language] || "es-ES", {maximumFractionDigits: digits, minimumFractionDigits: digits}) : "—";
}

function dateLabel(timestamp, withTime = false) {
  if (!timestamp) return "—";
  return new Intl.DateTimeFormat(localeFormats[app.language] || "es-ES", withTime
    ? {day:"2-digit", month:"short", year:"numeric", hour:"2-digit", minute:"2-digit"}
    : {day:"2-digit", month:"short", year:"2-digit"}
  ).format(new Date(timestamp * 1000));
}

function setTheme(theme) {
  const light = theme === "light";
  document.documentElement.dataset.theme = light ? "light" : "dark";
  document.querySelector('meta[name="theme-color"]')?.setAttribute("content", light ? "#f5faf7" : "#07110d");
  const button = $("theme-toggle");
  if (button) {
    button.querySelector("span:last-child").textContent = light ? t("themeDark") : t("themeLight");
    button.setAttribute("aria-label", light ? t("useDark") : t("useLight"));
    button.title = button.getAttribute("aria-label");
  }
  try { localStorage.setItem("guardian-theme", light ? "light" : "dark"); } catch (_) { /* El tema sigue funcionando aunque el navegador no guarde preferencias. */ }
}

function toggleTheme() {
  setTheme(document.documentElement.dataset.theme === "light" ? "dark" : "light");
}

function restoreTheme() {
  try { setTheme(localStorage.getItem("guardian-theme") === "light" ? "light" : "dark"); }
  catch (_) { setTheme("dark"); }
}

function relativeTime(timestamp) {
  if (!timestamp) return "Aún sin captura automática";
  const seconds = Math.max(0, Math.round(Date.now() / 1000 - Number(timestamp)));
  if (seconds < 90) return "Hace menos de un minuto";
  if (seconds < 3600) return `Hace ${Math.round(seconds / 60)} min`;
  if (seconds < 86400) return `Hace ${number(seconds / 3600, 0)} h`;
  return `Hace ${number(seconds / 86400, 0)} días`;
}

function renderWatchStatus() {
  const health = app.health || {};
  const capture = health.capture || {};
  const mode = health.mode || "disconnected";
  const evolution = app.overview?.diagnostic_evolution || {};
  const newSignals = evolution.available ? (evolution.new_rules || []).length : 0;
  const needsAttention = mode === "real" && (evolution.worsened || newSignals > 0);
  const card = $("watch-card");
  card.className = `watch-card ${needsAttention ? "attention" : mode === "real" && capture.enabled ? "active" : mode === "demo" ? "demo" : ""}`;
  $("watch-title").textContent = needsAttention
    ? (evolution.worsened ? "El diagnóstico ha empeorado" : "Nueva señal detectada")
    : mode === "real"
    ? (capture.enabled ? "Vigilancia activa" : "Coche real · vigilancia pausada")
    : mode === "demo" ? "Simulación activa" : "Vigilancia en pausa";
  const lastObservation = app.overview?.observed_at || capture.last_capture;
  $("watch-detail").textContent = mode === "disconnected"
    ? "Falta conectar Tessie"
    : needsAttention
      ? `${evolution.previous_level || "—"} → ${evolution.current_level || "—"} · ${newSignals} ${newSignals === 1 ? "señal nueva" : "señales nuevas"}`
      : `${relativeTime(lastObservation)} · lectura sin órdenes`;
  const stored = app.overview?.alert_history?.stored_records;
  const hours = capture.interval_minutes ? capture.interval_minutes / 60 : null;
  const interval = hours == null ? "—" : `${number(hours, Number.isInteger(hours) ? 0 : 1)} h`;
  $("watch-meta").textContent = `${stored == null ? "Histórico local" : `${number(stored)} alertas guardadas`} · intervalo ${interval}`;
  const recent = Number(app.overview?.alert_analysis?.recent_unique_codes || 0);
  const healthBadge = $("nav-health-badge");
  healthBadge.hidden = recent < 1;
  healthBadge.textContent = recent > 99 ? "99+" : String(recent);
}

function stateLabel(value) {
  return ({online:"En línea", asleep:"Dormido", offline:"Sin conexión", Charging:"Cargando", Complete:"Carga completa", Disconnected:"Desconectado", Stopped:"Carga detenida", P:"Aparcado", D:"En marcha", R:"Marcha atrás"})[value] || "Estado no informado";
}

async function api(path, options = {}) {
  let response;
  try { response = await fetch(path, {cache:"no-store", ...options}); }
  catch {
    const requestError = new Error("No se puede comunicar con el servidor local de Guardián.");
    requestError.code = "guardian_network";
    requestError.retryable = true;
    throw requestError;
  }
  let body;
  try { body = await response.json(); } catch { body = {error:"La respuesta del servidor no es válida."}; }
  if (!response.ok || body.ok === false) {
    const responseError = new Error(body.error || `Error ${response.status}`);
    responseError.code = body.error_code || "guardian_response";
    responseError.retryable = Boolean(body.retryable);
    throw responseError;
  }
  return body;
}

function toast(message, error = false) {
  const node = $("toast");
  node.textContent = message;
  node.classList.toggle("error", error);
  node.classList.add("show");
  window.clearTimeout(toast.timer);
  toast.timer = window.setTimeout(() => node.classList.remove("show"), Math.max(3500, message.length * 70));
}

function showView(name) {
  const target = document.querySelector(`.view[data-view="${name}"]`);
  if (!target || target.hidden) return;
  $$(".view").forEach(view => view.classList.toggle("active", view === target));
  $$(`[data-view-target]`).forEach(button => button.classList.toggle("active", button.dataset.viewTarget === name));
  $("page-title").textContent = t(`views.${name}`, name);
  history.replaceState(null, "", `#${name}`);
  window.scrollTo({top:0, behavior:"smooth"});
}

function setModeUI() {
  const health = app.health || {mode:"disconnected", connected:false};
  const mode = health.mode || "disconnected";
  const pill = $("mode-pill");
  pill.className = `mode-pill ${mode}`;
  pill.querySelector("span").textContent = mode === "real" ? t("real") : mode === "demo" ? t("demo") : t("disconnected");
  $("vehicle-dot").className = `live-dot ${mode === "real" ? "real" : health.connected ? "" : "offline"}`;
  const button = $("connect-button");
  button.classList.toggle("connected", mode === "real");
  button.querySelector("span:last-child").textContent = mode === "real" ? t("connected") : t("connect");
  $("remember-field").hidden = health.persistent_connection_supported !== true;
  $("remember-connection").checked = health.persistent_connection_supported === true;
  renderWatchStatus();
  $("mode-notice").classList.toggle("hidden", mode === "real");
  if (mode === "demo") {
    $("mode-notice").querySelector("p").innerHTML = `<b>${esc(t("simulation"))}</b><span>${esc(t("simulationHelp"))}</span>`;
  } else if (mode === "disconnected") {
    $("mode-notice").querySelector("p").innerHTML = "<b>Guardián está desconectado.</b><span>Conecta Tessie para consultar un vehículo o activa el simulador.</span>";
  }
}

function setLoading() {
  $("updated-label").textContent = ({es:"ESTADO GENERAL · ACTUALIZANDO",ca:"ESTAT GENERAL · ACTUALITZANT",eu:"EGOERA OROKORRA · EGUNERATZEN",gl:"ESTADO XERAL · ACTUALIZANDO",en:"OVERALL STATUS · UPDATING"}[app.language] || "ESTADO GENERAL · ACTUALIZANDO");
  $("refresh-button").disabled = true;
  $("refresh-button").querySelector("span").textContent = "↻";
}

function setReady() {
  $("refresh-button").disabled = false;
  const label = ({es:"ESTADO GENERAL",ca:"ESTAT GENERAL",eu:"EGOERA OROKORRA",gl:"ESTADO XERAL",en:"OVERALL STATUS"}[app.language] || "ESTADO GENERAL");
  $("updated-label").textContent = `${label} · ${new Intl.DateTimeFormat(localeFormats[app.language] || "es-ES", {hour:"2-digit",minute:"2-digit"}).format(new Date())}`;
}

function normalizeKm(value, state) {
  const parsed = Number(value);
  if (!Number.isFinite(parsed)) return null;
  // The vehicle state API always gives miles; gui_distance_units is only the screen's unit.
  return parsed * 1.609344;
}

function renderVehicleIdentity() {
  const vehicle = app.vehicles.find(item => item.vin === app.vin) || {};
  const profile = app.profile || {};
  const name = vehicle.display_name || app.overview?.state?.display_name || "Tesla";
  const remoteState = app.overview?.state?.state || vehicle.state;
  const detail = [profile.car_type === "models" ? "Model S" : profile.car_type, profile.model_year, profile.trim, stateLabel(remoteState)].filter(Boolean).join(" · ");
  $("vehicle-name").textContent = name;
  $("vehicle-subtitle").textContent = detail || (app.health?.mode === "demo" ? "Datos simulados" : "Vehículo conectado");
  if (app.health?.mode === "real") {
    $("vehicle-dot").className = `live-dot ${remoteState === "online" ? "real" : remoteState === "asleep" ? "asleep" : "offline"}`;
    $("vehicle-dot").title = remoteState === "online" ? "Coche real en línea" : remoteState === "asleep" ? "Coche real dormido · no está desconectado" : "Coche real sin conexión remota";
  }
  $("breadcrumb").textContent = name;
}

function applyCapabilityLayout() {
  const features = new Map((app.profile?.features || []).map(item => [item.id, item]));
  $$(`[data-feature]`).forEach(element => {
    const feature = features.get(element.dataset.feature);
    element.hidden = !!feature && !feature.visible;
  });
  $$(`[data-requires]`).forEach(element => {
    const feature = features.get(element.dataset.requires);
    element.hidden = !!feature && !feature.visible;
  });
}

function renderOverview() {
  const data = app.overview;
  if (!data) return;
  renderWatchStatus();
  const state = data.state || {};
  const charge = state.charge_state || {};
  const climate = state.climate_state || {};
  const vehicleState = state.vehicle_state || {};
  const level = data.diagnostic?.nivel_global || "verde";
  const recommendation = data.safe_to_drive?.recomendación || "EVALUACIÓN LIMITADA";
  const km = normalizeKm(charge.battery_range, state);
  const soc = Number(charge.battery_level);

  if (Number.isFinite(soc)) {
    $("battery-level").textContent = number(soc);
    $("battery-dial").style.setProperty("--level", Math.max(0, Math.min(soc, 100)));
    $("battery-progress").style.width = `${Math.max(0, Math.min(soc, 100))}%`;
    $("charge-now-level").textContent = number(soc);
  }
  $("battery-range").textContent = km === null ? "— km" : `${number(km, 1)} km`;
  $("range-context").textContent = km === null || !Number.isFinite(soc) ? d("rangeMissing", "Sin lectura de autonomía") : `${number(km * 100 / soc, 1)} ${d("rangeFull", "km normalizados al 100 %")}`;
  const real = app.trends?.efficiency?.real_range;   // What this car really does, not the rated figure
  if (app.language === "es" && real?.available && Number.isFinite(soc)) {
    $("battery-range").textContent = `${number(real.at_full_km * soc / 100)} km`;
    $("range-context").textContent = `Según tus últimos ${number(real.trips)} viajes; el coche dice ${km === null ? "—" : number(km)} km`;
  }
  $("charge-limit").textContent = charge.charge_limit_soc == null ? "—" : `${number(charge.charge_limit_soc)} %`;
  $("charging-state").textContent = stateLabel(charge.charging_state);
  $("battery-badge").textContent = charge.charging_state === "Charging" ? d("charging", "Cargando") : d("available", "Disponible");
  const batteryHealth = data.battery_health?.latest || {};
  if (batteryHealth.health_percent != null) {
    const capacityText = batteryHealth.capacity == null ? "" : ` · ${number(batteryHealth.capacity, 1)} kWh`;
    $("battery-health-value").textContent = `${number(batteryHealth.health_percent, 1)} %${capacityText}`;
  } else if (batteryHealth.capacity != null) {
    $("battery-health-value").textContent = `${number(batteryHealth.capacity, 1)} kWh estimados`;
  } else {
    $("battery-health-value").textContent = "No publicado";
  }

  $("inside-temp").textContent = climate.inside_temp == null ? "—" : `${number(climate.inside_temp, 1)}°`;
  $("outside-temp").textContent = climate.outside_temp == null ? "—" : `${number(climate.outside_temp, 1)}°`;
  $("climate-badge").textContent = climate.is_climate_on ? d("on", "Encendido") : d("off", "Apagado");
  $("climate-detail").textContent = climate.is_preconditioning ? "Preacondicionando" : climate.is_climate_on ? d("on", "Activo") : d("idle", "En reposo");

  const locked = vehicleState.locked;
  $("security-badge").textContent = locked === true ? d("protected", "Protegido") : locked === false ? d("open", "Abierto") : d("noData", "Sin dato");
  $("lock-label").textContent = locked === true ? d("locked", "Vehículo bloqueado") : locked === false ? d("unlocked", "Vehículo desbloqueado") : d("unpublished", "Estado no publicado");
  $("security-symbol").innerHTML = `<svg viewBox="0 0 24 24" width="1em" height="1em" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" aria-hidden="true"><rect x="5" y="11" width="14" height="9" rx="2"/><path d="${locked === true ? "M8 11V8a4 4 0 0 1 8 0v3" : "M8 11V8a4 4 0 0 1 7.6-1.7"}"/></svg>`;
  $("vehicle-state").textContent = stateLabel(state.drive_state?.shift_state || state.state);

  const verdict = $("drive-verdict");
  verdict.className = `drive-verdict ${level === "rojo" ? "red" : level === "ámbar" ? "amber" : "green"}`;
  $("verdict-symbol").textContent = level === "rojo" ? "!" : level === "ámbar" ? "△" : "✓";
  $("verdict-label").textContent = recommendation;
  const driveReasons = data.safe_to_drive?.motivos || [];
  $("verdict-copy").textContent = driveReasons[0] || data.safe_to_drive?.alcance || "Solo datos remotos disponibles";
  $("verdict-copy").title = [...driveReasons, data.safe_to_drive?.alcance].filter(Boolean).join(" · ");
  $("status-title").textContent = level === "rojo" ? d("critical", "Atención necesaria.") : level === "ámbar" ? d("watch", "Hay algo que vigilar.") : d("clear", "Sin señales críticas.");
  const firstFinding = data.diagnostic?.hallazgos?.[0];
  $("status-copy").textContent = firstFinding ? localizedFinding(firstFinding).inferencia : (app.language === "en" ? "Available remote signals show no anomalies at this time. This does not replace a physical inspection." : app.language === "ca" ? "Els senyals remots disponibles no mostren anomalies ara mateix. Això no substitueix una inspecció física." : app.language === "eu" ? "Eskuragarri dauden urruneko seinaleek ez dute anomaliarik erakusten une honetan. Horrek ez du ikuskapen fisikoa ordezkatzen." : app.language === "gl" ? "Os sinais remotos dispoñibles non mostran anomalías neste momento. Isto non substitúe unha inspección física." : "Las señales remotas disponibles no muestran anomalías en este momento. Esto no sustituye una inspección física.");
  const checks = checkRows(), known = checks.filter(item => item.estado !== "sin datos").length;
  if (checks.length && level === "verde") $("status-copy").textContent = known
    ? `${known} de ${checks.length} comprobaciones tienen datos y ninguna pide vigilar nada. Lo demás no se puede medir a distancia o aún no tiene lectura.`
    : "Todavía no hay medidas para dar un diagnóstico. Eso no significa que el coche esté bien.";
  $("charge-now-title").textContent = charge.charging_state === "Charging" ? `Cargando a ${number(charge.charger_power)} kW` : stateLabel(charge.charging_state);
  $("charge-now-copy").textContent = Number.isFinite(soc) ? `Batería al ${number(soc)} % y límite configurado al ${number(charge.charge_limit_soc)} %.` : "No hay lectura de carga disponible.";

  renderFindings();
  renderBatteryHealth();
  renderHealth();
  applyFixedLocale();
}

function fallbackFindings() {
  const data = app.overview || {};
  const battery = data.battery || {};
  const state = data.state || {};
  const charge = state.charge_state || {};
  const alerts = data.alerts?.results || [];
  const rows = [];
  if (battery.module_temp_min != null && battery.module_temp_max != null) {
    const delta = Number(battery.module_temp_max) - Number(battery.module_temp_min);
    rows.push({nivel:delta >= 10 ? "ámbar" : "verde", hecho_observado:`Diferencia térmica del pack: ${number(delta,1)} °C`, inferencia:delta >= 10 ? "La dispersión térmica merece seguimiento en condiciones comparables." : "La lectura térmica actual no presenta una dispersión elevada.", regla:"hv_temperature_spread", tipo:"HECHO OBSERVADO"});
  }
  if (charge.battery_level != null) rows.push({nivel:"verde", hecho_observado:`SOC comunicado por el vehículo: ${number(charge.battery_level)} %`, inferencia:"Lectura disponible; por sí sola no mide la salud de la batería.", regla:"state_of_charge", tipo:"HECHO OBSERVADO"});
  rows.push({nivel:alerts.length ? "ámbar" : "verde", hecho_observado:alerts.length ? `${alerts.length} alertas de firmware recibidas` : "Sin alertas de firmware recibidas", inferencia:alerts.length ? "Hay que interpretar cada código y su recurrencia." : "La ausencia de alertas remotas no descarta fallos mecánicos o intermitentes.", regla:"firmware_alerts", tipo:"HECHO OBSERVADO"});
  return rows;
}

/* The API deliberately keeps the original Spanish sentence for auditability.
   The UI does not translate that free-form sentence: it renders each known
   diagnostic rule from its facts.  This prevents a half-translated report
   when a number or plural changes. */
function localizedFinding(item) {
  if (app.language === "es") return item;
  const evidence = item.evidencia || {};
  const count = value => number(value || 0);
  const outliers = count(evidence.sesiones_atípicas);
  const recentCodes = count(evidence.last_30_days);
  const recentUnique = count(evidence.recent_unique_codes);
  const watch = count(evidence.watch_groups);
  const text = {
    ca: {
      standby_outlier: [`${outliers} sessions atípiques de consum en repòs davant de l'historial propi`, "La pèrdua de bateria va ser estadísticament atípica entre repòs comparables. No identifica el component responsable ni demostra una avaria."],
      charge_transfer_outlier: [`${outliers} sessions atípiques de transferència d'energia davant de càrregues del mateix tipus`, "La relació entre l'energia afegida i la utilitzada va ser estadísticament baixa davant de l'historial propi. Pot dependre del punt, la temperatura o el condicionament; no demostra una avaria del carregador del cotxe."],
      firmware_alerts: [`${count(evidence.records)} registres històrics agrupats en ${count(evidence.unique_codes)} codis`, `${recentCodes} registres de ${recentUnique} codis en 30 dies; ${count(evidence.last_24_hours)} en les últimes 24 hores i ${watch} grups requereixen vigilància per recurrència, impacte o reaparició. El total històric no representa avaries actives.`],
      hv_temperature_spread: [`Diferència tèrmica del paquet: ${number(evidence.max - evidence.min, 1)} °C`, "La dispersió tèrmica és elevada i convé vigilar-la en condicions comparables."],
      standby_drain: [`Consum en repòs informat: ${number(evidence.phantom_drain_percent)} %`, "El valor puntual és alt; pot dependre de Sentry, del clima o de despertars."],
      range_trend: [item.hecho_observado, "La tendència és compatible amb degradació o amb un canvi de calibratge o temperatura; no prova la capacitat real."],
      charging_power: ["Estat de càrrega amb potència 0 kW", "La càrrega pot estar interrompuda o negociant; una lectura aïllada no confirma una avaria."],
      ambient_temperature: [item.hecho_observado, "Una condició extrema afecta l'autonomia i la càrrega."],
    },
    eu: {
      standby_outlier: [`${outliers} atsedeneko kontsumo-saio atipiko norberaren historiaren aldean`, "Bateriaren galera estatistikoki atipikoa izan zen atsedenaldi konparagarrien artean. Ez du osagai arduraduna identifikatzen, ezta matxura frogatzen ere."],
      charge_transfer_outlier: [`${outliers} energia-transferentziako saio atipiko mota bereko kargen aldean`, "Gehitutako eta erabilitako energiaren erlazioa estatistikoki baxua izan zen norberaren historian. Karga-puntuaren, tenperaturaren edo egokitzearen araberakoa izan daiteke; ez du autoaren kargagailuaren matxura frogatzen."],
      firmware_alerts: [`${count(evidence.records)} erregistro historiko ${count(evidence.unique_codes)} kodetan multzokatuta`, `${recentCodes} erregistro ${recentUnique} kodetatik 30 egunetan; ${count(evidence.last_24_hours)} azken 24 orduetan eta ${watch} taldek zaintza behar dute errepikapenagatik, eraginagatik edo berragerpenagatik. Guztizko historikoak ez du matxura aktiborik adierazten.`],
      hv_temperature_spread: [`Pakete termikoaren aldea: ${number(evidence.max - evidence.min, 1)} °C`, "Sakabanaketa termikoa handia da eta baldintza konparagarrietan zaintzea komeni da."],
      standby_drain: [`Jakinarazitako atsedeneko kontsumoa: ${number(evidence.phantom_drain_percent)} %`, "Balio puntuala handia da; Sentry, klima edo esnatzeen araberakoa izan daiteke."],
      range_trend: [item.hecho_observado, "Joera degradazioarekin edo kalibrazio- edo tenperatura-aldaketarekin bateragarria da; ez du benetako edukiera frogatzen."],
      charging_power: ["Kargatzeko egoera 0 kW-ko potentziarekin", "Karga etenda edo negoziatzen egon daiteke; irakurketa bakar batek ez du matxura baieztatzen."],
      ambient_temperature: [item.hecho_observado, "Muturreko baldintzak autonomiari eta kargari eragiten die."],
    },
    gl: {
      standby_outlier: [`${outliers} sesións atípicas de consumo en repouso fronte ao historial propio`, "A perda de batería foi estatisticamente atípica entre repousos comparables. Non identifica o compoñente responsable nin demostra unha avaría."],
      charge_transfer_outlier: [`${outliers} sesións atípicas de transferencia de enerxía fronte a cargas do mesmo tipo`, "A relación entre a enerxía engadida e a usada foi estatisticamente baixa fronte ao historial propio. Pode depender do punto, da temperatura ou do acondicionamento; non demostra unha avaría do cargador do coche."],
      firmware_alerts: [`${count(evidence.records)} rexistros históricos agrupados en ${count(evidence.unique_codes)} códigos`, `${recentCodes} rexistros de ${recentUnique} códigos en 30 días; ${count(evidence.last_24_hours)} nas últimas 24 horas e ${watch} grupos requiren vixilancia por recorrencia, impacto ou reaparición. O total histórico non representa avarías activas.`],
      hv_temperature_spread: [`Diferenza térmica do paquete: ${number(evidence.max - evidence.min, 1)} °C`, "A dispersión térmica é elevada e convén vixiala en condicións comparables."],
      standby_drain: [`Consumo en repouso informado: ${number(evidence.phantom_drain_percent)} %`, "O valor puntual é alto; pode depender de Sentry, do clima ou de espertadas."],
      range_trend: [item.hecho_observado, "A tendencia é compatible con degradación ou cun cambio de calibración ou temperatura; non proba a capacidade real."],
      charging_power: ["Estado de carga con potencia de 0 kW", "A carga pode estar interrompida ou negociando; unha lectura illada non confirma unha avaría."],
      ambient_temperature: [item.hecho_observado, "Unha condición extrema afecta á autonomía e á carga."],
    },
    en: {
      standby_outlier: [`${outliers} unusual standby-consumption sessions compared with the car's own history`, "Battery loss was statistically unusual among comparable idle periods. It does not identify the responsible component or prove a fault."],
      charge_transfer_outlier: [`${outliers} unusual energy-transfer sessions compared with charging sessions of the same type`, "The ratio between energy added and used was statistically low compared with the car's own history. It may depend on the charge point, temperature or conditioning; it does not prove a fault in the car's charger."],
      firmware_alerts: [`${count(evidence.records)} historical records grouped into ${count(evidence.unique_codes)} codes`, `${recentCodes} records from ${recentUnique} codes in 30 days; ${count(evidence.last_24_hours)} in the last 24 hours and ${watch} groups need monitoring because of recurrence, impact or reappearance. The historical total does not represent active faults.`],
      hv_temperature_spread: [`Battery-pack temperature spread: ${number(evidence.max - evidence.min, 1)} °C`, "Temperature spread is elevated and should be monitored under comparable conditions."],
      standby_drain: [`Reported standby consumption: ${number(evidence.phantom_drain_percent)} %`, "The individual value is high; it may depend on Sentry, climate control or wake-ups."],
      range_trend: [item.hecho_observado, "The trend is consistent with degradation or a change in calibration or temperature; it does not prove actual capacity."],
      charging_power: ["Charging state with 0 kW power", "Charging may be interrupted or negotiating; a single reading does not confirm a fault."],
      ambient_temperature: [item.hecho_observado, "An extreme condition affects range and charging."],
    },
  }[app.language]?.[item.clave_de_mensaje || item.regla];
  return text ? {...item, hecho_observado:text[0], inferencia:text[1]} : item;
}

/* What was checked, with its result. «Sin datos» is grey, never green: silence is not «fine». */
const CHECK_TONE = {"atención":["red","!","Atención"],"vigilar":["amber","△","Vigilar"],"anotado":["neutral","i","Anotado"],"correcto":["green","✓","Correcto"],"sin datos":["neutral","–","Sin datos"]};
const checkRows = () => app.language === "es" ? app.overview?.diagnostic?.comprobaciones || [] : [];

function renderFindings() {
  const checks = checkRows();
  if (checks.length) {
    const warnings = (app.overview.diagnostic.hallazgos || []).filter(item => item.nivel !== "verde").slice(0, 3)
      .map(item => [item.nivel === "rojo" ? CHECK_TONE["atención"] : CHECK_TONE.vigilar, item.hecho_observado, item.inferencia]);
    const rest = checks.filter(item => !["vigilar", "atención", "sin datos"].includes(item.estado)).map(item => [CHECK_TONE[item.estado] || CHECK_TONE["sin datos"], item.nombre, [item.resultado, item.detalle].filter(Boolean).join(". ")]);
    $("finding-grid").innerHTML = [...warnings, ...rest].slice(0, 3).map(([[tone, symbol, label], title, copy]) =>
      `<article class="finding ${tone}"><span class="finding-icon">${symbol}</span><div><b>${esc(title)}</b><p>${esc(copy || "")}</p><small>${esc(label.toUpperCase())}</small></div></article>`).join("")
      || `<div class="chart-empty">Todavía no hay ninguna comprobación con datos.</div>`;
    return;
  }
  const findings = [...(app.overview?.diagnostic?.hallazgos || [])];
  const rows = findings.length ? findings.map(item => ({...localizedFinding(item),tipo:d("explainedInference", "INFERENCIA EXPLICADA")})) : fallbackFindings().map(localizedFinding);
  $("finding-grid").innerHTML = rows.slice(0, 3).map(item => {
    const tone = item.nivel === "rojo" ? "red" : item.nivel === "ámbar" ? "amber" : "green";
    const symbol = tone === "red" ? "!" : tone === "amber" ? "△" : "✓";
    return `<article class="finding ${tone}"><span class="finding-icon">${symbol}</span><div><b>${esc(item.hecho_observado || item.regla)}</b><p>${esc(item.inferencia || "Sin interpretación disponible.")}</p><small>${esc(item.tipo || "HECHO E INFERENCIA")}</small></div></article>`;
  }).join("");
}

function renderBatteryHealth() {
  const summary = app.overview?.battery_health || {};
  const latest = summary.latest || {};
  const panel = $("battery-health-panel");
  panel.hidden = !summary.available;
  if (!summary.available) return;

  const values = {
    health_percent: ["battery-health-percent", " %"],
    degradation_percent: ["battery-degradation-percent", " %"],
    capacity: ["battery-capacity", " kWh"],
    max_range: ["battery-max-range", " km"],
  };
  Object.entries(values).forEach(([field, [id, unit]]) => {
    const tile = panel.querySelector(`[data-battery-health-field="${field}"]`);
    const available = latest[field] != null;
    tile.hidden = !available;
    if (available) $(id).textContent = `${number(latest[field], 1)}${unit}`;
  });

  const trend = summary.trend || {};
  const comparable = trend.status === "comparable";
  const dailySamples = Number(trend.daily_samples || 0);
  $("battery-health-trend-badge").textContent = comparable ? `${number(trend.span_days)} días comparables` : `${number(dailySamples)} ${dailySamples === 1 ? "muestra diaria" : "muestras diarias"}`;
  const preferredChange = trend.changes?.health_percent || trend.changes?.capacity || trend.changes?.max_range;
  if (comparable && preferredChange) {
    const sign = Number(preferredChange.delta) > 0 ? "+" : "";
    $("battery-health-trend-title").textContent = `Cambio local observado: ${sign}${number(preferredChange.delta, 2)}`;
  } else {
    $("battery-health-trend-title").textContent = "Reuniendo muestras comparables";
  }
  $("battery-health-method-copy").textContent = `${summary.method || "Estimación BMS registrada por Tessie."} ${trend.interpretation || ""}`.trim();
}

function renderHealth() {
  const diagnostic = app.overview?.diagnostic || {};
  const level = diagnostic.nivel_global || "verde";
  const score = level === "rojo" ? "ALTO" : level === "ámbar" ? "VIGILAR" : "OK";
  $("health-score").textContent = score;
  $("health-ring").className = `health-ring ${level === "rojo" ? "red" : level === "ámbar" ? "amber" : "green"}`;
  $("health-title").textContent = level === "rojo" ? "Señales que requieren atención" : level === "ámbar" ? "Seguimiento recomendado" : "Sin anomalías remotas observadas";
  $("health-copy").textContent = diagnostic.aviso || "Diagnóstico orientativo basado en datos remotos.";
  const features = app.profile?.features || [];
  const confirmed = features.filter(item => item.status === "confirmed").length;
  $("coverage-ratio").textContent = `${confirmed} ${window.guardianTraduce ? "of" : "de"} ${features.length}`;
  $("coverage-copy").textContent = `${confirmed} familias de funciones están respaldadas por señales explícitas de esta unidad.`;

  const checks = checkRows();
  if (checks.length) {
    const known = checks.filter(item => item.estado !== "sin datos").length;
    $("coverage-ratio").textContent = `${known} ${window.guardianTraduce ? "of" : "de"} ${checks.length}`;
    $("coverage-copy").textContent = "comprobaciones con datos. Las demás no se pueden medir a distancia o aún no tienen lectura; eso no significa que estén bien.";
    if (!known) {
      $("health-score").textContent = "—";
      $("health-ring").className = "health-ring neutral";
      $("health-title").textContent = "Sin datos para dar un diagnóstico";
    }
  }
  const warnings = (diagnostic.hallazgos || []).filter(item => item.nivel !== "verde");
  const rows = checks.length ? warnings : [...(diagnostic.hallazgos || [])];
  if (!rows.length && !checks.length) rows.push(...fallbackFindings());
  const checkHtml = checks.map(item => {
    const [tone, symbol, label] = CHECK_TONE[item.estado] || CHECK_TONE["sin datos"];
    return `<article class="evidence-row"><span class="evidence-state ${tone}">${symbol}</span><div><b>${esc(item.nombre)}</b><small>${esc(label)}${item.fecha ? ` · ${dateLabel(item.fecha,true)}` : ""}</small></div><p>${esc([item.resultado, item.detalle].filter(Boolean).join(". "))}</p><span class="evidence-kind">${item.estado === "sin datos" ? "" : `FIABILIDAD ${esc(String(item.confianza || "").toUpperCase())}`}</span></article>`;
  }).join("");
  $("evidence-list").innerHTML = rows.map(item => {
    const tone = item.nivel === "rojo" ? "red" : item.nivel === "ámbar" ? "amber" : "green";
    const inspect = item.regla === "firmware_alerts" ? `<button class="text-button evidence-action" data-alert-jump>Examinar códigos →</button>` : "";
    return `<article class="evidence-row"><span class="evidence-state ${tone}">${tone === "green" ? "✓" : tone === "amber" ? "△" : "!"}</span><div><b>${esc(item.hecho_observado || item.regla)}</b><small>Regla: ${esc(item.regla || "observación")}</small></div><p>${esc(item.inferencia || "Sin inferencia añadida.")}${inspect}</p><span class="evidence-kind">${esc(item.acción_recomendada ? "HECHO + INFERENCIA" : "HECHO OBSERVADO")}</span></article>`;
  }).join("") + checkHtml;
  $$(`[data-alert-jump]`).forEach(button => button.addEventListener("click", () => $("alert-explorer").scrollIntoView({behavior:"smooth",block:"start"})));
  renderSubsystems();
  renderAlertExplorer();
}

function renderSubsystems() {
  const report = app.overview?.subsystems;
  if (!report) {
    $("subsystem-grid").innerHTML = `<div class="chart-empty">El mapa por subsistemas no está disponible.</div>`;
    return;
  }
  const summary = report.summary || {};
  $("subsystem-summary").innerHTML = `<span><b>${number(summary.with_remote_evidence)}</b> con evidencia remota</span><span class="amber"><b>${number(summary.watch)}</b> a vigilar</span><span class="neutral"><b>${number(summary.unavailable)}</b> sin cobertura</span>`;
  $("subsystem-grid").innerHTML = (report.systems || []).map((system,index) => {
    const tone = system.level === "rojo" ? "red" : system.level === "ámbar" ? "amber" : system.level === "verde" ? "green" : "neutral";
    const icon = tone === "red" ? "!" : tone === "amber" ? "△" : tone === "green" ? "✓" : "·";
    const evidence = (system.evidence || []).map(item => `<li><span>${esc(item.label)}</span><b>${esc(item.value)}</b><small>${esc(item.source)}</small></li>`).join("");
    const missing = (system.missing || []).map(item => `<li>${esc(item)}</li>`).join("");
    const alerts = system.alerts || {};
    const alertItems = (alerts.items || []).map(item => `<button data-alert-code="${esc(item.code)}"><span>${esc(item.code)}</span><b>${number(item.occurrences)}×</b><small>${item.resolved ? "Atendida" : esc(item.status || "Sin estado")}</small></button>`).join("");
    const coverage = system.health_signal_available ? "Señal directa disponible" : alerts.codes ? "Solo alertas relacionadas" : "Sin señal de estado";
    return `<details class="subsystem-card ${tone}" ${index < 3 || tone === "red" ? "open" : ""}><summary><span class="subsystem-icon">${icon}</span><div><b>${esc(system.label)}</b><small>${esc(system.status)}</small></div><span class="subsystem-coverage">${esc(coverage)}</span><i>⌄</i></summary><div class="subsystem-body"><p>${esc(system.explanation)}</p><div class="subsystem-facts"><span><b>${number(alerts.recent_codes)}</b> recientes pendientes</span><span><b>${number(alerts.historical_codes)}</b> históricas</span><span><b>${number(alerts.attended_codes)}</b> atendidas</span></div>${evidence ? `<ul class="subsystem-evidence">${evidence}</ul>` : ""}${alertItems ? `<div class="subsystem-alerts"><span>CÓDIGOS RELACIONADOS</span>${alertItems}</div>` : ""}${missing ? `<div class="subsystem-missing"><span>FUERA DE COBERTURA</span><ul>${missing}</ul></div>` : ""}<small class="subsystem-description">${esc(system.description)}</small></div></details>`;
  }).join("");
  $$(`[data-alert-code]`).forEach(button => button.addEventListener("click", () => {
    app.alertFilter = "all";
    app.alertQuery = button.dataset.alertCode.toLowerCase();
    renderAlertExplorer();
    $("alert-explorer").scrollIntoView({behavior:"smooth",block:"start"});
  }));

  const timeline = report.timeline || [];
  $("timeline-count").textContent = `${number(timeline.length)} ${timeline.length === 1 ? "evento" : "eventos"}`;
  $("maintenance-timeline").innerHTML = timeline.map(event => {
    const tone = event.level === "verde" ? "green" : event.level === "ámbar" ? "amber" : "neutral";
    return `<article class="timeline-event ${tone}"><time>${dateLabel(event.timestamp,true)}</time><span class="timeline-dot"></span><div><span>${esc(event.subsystem || "Sin clasificar")}</span><b>${esc(event.title)} · ${esc(event.code || "")}</b><p>${esc(event.detail || "Sin detalle")}</p></div></article>`;
  }).join("") || `<div class="chart-empty">Aún no hay alertas o reparaciones que ordenar.</div>`;
  $("subsystem-method").innerHTML = (report.method || []).map(item => `<span><i>i</i>${esc(item)}</span>`).join("");
}

function alertTimeLabel(group) {
  if (group.days_since_last == null) return "Fecha no disponible";
  if (group.days_since_last === 0) return "Última vez hoy";
  if (group.days_since_last === 1) return "Última vez ayer";
  return `Última vez hace ${number(group.days_since_last)} días`;
}

function renderAlertExplorer() {
  const summary = app.overview?.alert_analysis;
  if (!summary) {
    $("alert-summary-copy").textContent = "Tessie no ha entregado un historial interpretable.";
    $("alert-groups").innerHTML = `<div class="chart-empty">Historial no disponible.</div>`;
    return;
  }
  $("alert-records").textContent = number(summary.records);
  $("alert-codes").textContent = number(summary.unique_codes);
  $("alert-recent").textContent = number(summary.last_30_days);
  $("alert-today").textContent = number(summary.last_24_hours);
  $("alert-title").textContent = `${number(summary.records)} registros no son ${number(summary.records)} averías activas.`;
  // Driver notices (_u: door open, brake to shift) apart from technical codes.
  const notices = summary.recent_driver_notice_codes || 0, technical = (summary.recent_unique_codes || 0) - notices;
  $("alert-recent-copy").textContent = `${number(technical)} ${technical === 1 ? "código técnico" : "códigos técnicos"}` + (notices ? ` · ${number(notices)} ${notices === 1 ? "aviso" : "avisos"} al conductor` : "");
  const historicalRecordLabel = summary.historical_records === 1 ? "registro" : "registros";
  const historicalCodeLabel = summary.historical_codes === 1 ? "código" : "códigos";
  const historicalVerb = summary.historical_records === 1 ? "queda" : "quedan";
  $("alert-summary-copy").textContent = `${number(summary.records)} ocurrencias desde ${dateLabel(summary.oldest)} agrupadas en ${number(summary.unique_codes)} códigos. ${number(summary.last_30_days)} ocurrieron en 30 días; ${number(summary.historical_records)} ${historicalRecordLabel} de ${number(summary.historical_codes)} ${historicalCodeLabel} ${historicalVerb} en Históricas.`;
  $("alert-limitations").innerHTML = (summary.limitations || []).map(item => `<span><i>i</i>${esc(item)}</span>`).join("");

  $$(`[data-alert-filter]`).forEach(button => {
    button.classList.toggle("active", button.dataset.alertFilter === app.alertFilter);
    button.onclick = () => { app.alertFilter=button.dataset.alertFilter; renderAlertExplorer(); };
  });
  const search = $("alert-search");
  if (search.value !== app.alertQuery) search.value = app.alertQuery;
  search.oninput = () => { app.alertQuery=search.value.trim().toLowerCase(); renderAlertGroups(summary.groups || []); };
  renderAlertGroups(summary.groups || []);
}

function renderAlertGroups(groups) {
  const query = app.alertQuery;
  const filtered = groups.filter(group => {
    const matchesFilter = app.alertFilter === "all" ||
      (app.alertFilter === "recent" && group.last_30_days > 0) ||
      (app.alertFilter === "impact" && group.impact) ||
      (app.alertFilter === "recurrent" && group.occurrences > 1 && group.status !== "historical") ||
      (app.alertFilter === "historical" && group.status === "historical");
    const haystack = [group.code,group.description,group.impact,...(group.messages || [])].join(" ").toLowerCase();
    return matchesFilter && (!query || haystack.includes(query));
  });
  $("alert-groups").innerHTML = filtered.map((group,index) => {
    const dictionary = group.community_dictionary;
    const localDefinition = dictionary?.translations?.es || dictionary?.translation_es || "";
    const headline = localDefinition || group.description || "Sin descripción publicada";
    const messages = (group.messages || []).map(message => `<li>${esc(message)}</li>`).join("") || `<li>No hay mensaje visible para el conductor.</li>`;
    const incidence = group.incidence_rate == null ? "No publicada" : `${number(Number(group.incidence_rate) * (Number(group.incidence_rate) <= 1 ? 100 : 1),4)}${Number(group.incidence_rate) <= 1 ? " %" : ""}`;
    const resolved = !!group.resolution?.confirmed;
    const reappeared = !!group.resolution?.reappeared;
    const resolutionControl = resolved
      ? `<div class="resolution-control resolved"><span>Atendida el ${dateLabel(group.resolution.resolved_at,true)}${group.resolution.note ? ` · ${esc(group.resolution.note)}` : ""}</span><button data-alert-reopen="${esc(group.code)}">Marcar como pendiente</button></div>`
      : `<div class="resolution-control ${reappeared ? "reappeared" : ""}"><input data-alert-note="${esc(group.code)}" maxlength="500" placeholder="Nota: reparación, pieza cambiada, revisión…"><button data-alert-resolve="${esc(group.code)}">Marcar como atendida</button></div>`;
    const statusText = resolved ? `${group.status_label} · atendida` : reappeared ? `${group.status_label} · reaparecida` : group.status_label;
    const contextValues = group.context?.values || {};
    const contextParts = [
      contextValues.soc == null ? null : `SOC ${number(contextValues.soc)} %`,
      contextValues.outside_temp_c == null ? null : `${number(contextValues.outside_temp_c,1)} °C exterior`,
      contextValues.charging_state ? stateLabel(contextValues.charging_state) : null,
      contextValues.shift_state ? stateLabel(contextValues.shift_state) : null,
    ].filter(Boolean);
    const context = group.context
      ? `<article><span>CONTEXTO CERCANO</span><p><b>${dateLabel(group.context.captured_at,true)}</b><br>${esc(contextParts.join(" · ") || "Captura local sin valores contextuales adicionales.")}<br><small>${esc(group.context.caveat)}</small></p></article>`
      : `<article><span>CONTEXTO CERCANO</span><p>No existe una captura local a menos de 12 horas de esta ocurrencia.</p></article>`;
    const dictionaryUi = {es:["DICCIONARIO LOCAL","Explicación local en castellano; consulta el original para el detalle técnico","Ver definición original en inglés"],ca:["DICCIONARI LOCAL","Explicació local; consulteu l'original per al detall tècnic","Veure la definició original en anglès"],eu:["TOKIKO HIZTEGIA","Tokiko azalpena; xehetasun teknikorako ikusi jatorrizkoa","Ikusi jatorrizko definizio ingelesa"],gl:["DICIONARIO LOCAL","Explicación local; consulta o orixinal para o detalle técnico","Ver a definición orixinal en inglés"],en:["LOCAL DICTIONARY","Local explanation; see the original for technical detail","View original English definition"]}[app.language] || [];
    const dictionaryCard = dictionary ? `<article class="community-dictionary"><span>${dictionaryUi[0]} · ${esc(dictionary.license)}</span><p><b>${esc(dictionary.title)}</b><br>${esc(localDefinition || "—")}</p><small>${dictionaryUi[1]} · ${esc(dictionary.source)}</small><details class="dictionary-original"><summary>${dictionaryUi[2]}</summary><p>${esc(dictionary.definition_original || "—")}</p></details></article>` : "";
    const publishedImpact = dictionary && group.impact ? `<details class="dictionary-original"><summary>Ver impacto original publicado por Tessie</summary><p>${esc(group.impact)}</p></details>` : `<p>${esc(group.impact || "Tessie no declara un impacto para este código.")}</p>`;
    return `<details class="alert-group ${esc(group.status)} ${resolved ? "resolved" : ""} ${reappeared ? "reappeared" : ""}" ${index === 0 && filtered.length <= 4 ? "open" : ""}><summary><span class="alert-state">${esc(statusText)}</span><div><b>${esc(group.code)}</b><small>${esc(headline)}</small></div><span class="alert-count">${number(group.occurrences)}×<small>${esc(alertTimeLabel(group))}</small></span><span class="disclosure">⌄</span></summary><div class="alert-detail"><div class="alert-timeline"><span><b>${dateLabel(group.first_seen,true)}</b><small>Primera observación</small></span><i></i><span><b>${dateLabel(group.last_seen,true)}</b><small>Última observación</small></span><i></i><span><b>${number(group.last_30_days)}</b><small>Últimos 30 días</small></span></div><div class="alert-classification"><span>${esc(group.subsystem?.label || "Sin clasificar")}</span><small>${esc(group.subsystem?.basis || "Sin base de clasificación")} · clasificación de Guardián, no severidad oficial</small></div><div class="alert-detail-grid"><article><span>${dictionary ? "DESCRIPCIÓN EN CASTELLANO" : "DESCRIPCIÓN PUBLICADA"}</span><p>${esc(localDefinition || group.description || "No publicada")}</p></article><article><span>IMPACTO PUBLICADO</span>${publishedImpact}</article><article><span>MENSAJE ORIGINAL DEL VEHÍCULO</span><ul>${messages}</ul></article><article><span>RECURRENCIA</span><p><b>${esc(group.trend_label)}</b><br>${number(group.last_90_days)} ocurrencias en 90 días; ${number(group.previous_90_days)} entre 30 y 120 días atrás.</p></article><article><span>¿ESTÁ RESUELTA?</span><p><b>${esc(group.resolution?.label || "No confirmado")}</b><br>${esc(group.resolution?.explanation || "No hay un estado explícito de resolución.")}</p>${resolutionControl}</article><article><span>SIGUIENTE PASO PRUDENTE</span><p>${esc(group.recommendation)}</p></article>${context}${dictionaryCard}</div><div class="alert-source-meta"><span>Incidencia de flota: ${esc(incidence)}</span><span>Recuento reciente de flota: ${group.recent_fleet_count == null ? "No publicado" : number(group.recent_fleet_count)}</span><span>Modelo de estado: hecho → recurrencia → inferencia</span></div></div></details>`;
  }).join("") || `<div class="chart-empty">Ningún código coincide con este filtro.</div>`;
  $$(`[data-alert-resolve]`).forEach(button => button.addEventListener("click", () => updateAlertResolution(button.dataset.alertResolve, true)));
  $$(`[data-alert-reopen]`).forEach(button => button.addEventListener("click", () => updateAlertResolution(button.dataset.alertReopen, false)));
}

async function updateAlertResolution(code, resolved) {
  if (!app.vin || !code) return;
  const input = resolved ? document.querySelector(`[data-alert-note="${CSS.escape(code)}"]`) : null;
  try {
    await api(`/api/vehicle/${encodeURIComponent(app.vin)}/alerts/${encodeURIComponent(code)}/resolution`, resolved
      ? {method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({note:input?.value || ""})}
      : {method:"DELETE"});
    toast(resolved ? "Alerta marcada como atendida. Se reabrirá si vuelve a aparecer." : "Alerta devuelta a pendiente.");
    await loadAll();
  } catch (error) { toast(error.message,true); }
}

function chartDimensions(container) {
  return {width:720, height:container.classList.contains("large") ? 310 : 158, left:48, right:44, top:14, bottom:28};
}

function pathFor(points) {
  return points.map((point, index) => `${index ? "L" : "M"}${point.x.toFixed(1)},${point.y.toFixed(1)}`).join(" ");
}

function renderChart(containerId, series, options) {
  const container = $(containerId);
  container.innerHTML = "";
  if (!series?.length) {
    container.innerHTML = `<div class="chart-empty">Todavía no hay datos suficientes<br>para dibujar esta serie.</div>`;
    return;
  }
  const d = chartDimensions(container);
  const timestamps = series.map(point => Number(point.timestamp));
  const values = series.map(point => Number(point[options.valueKey])).filter(Number.isFinite);
  if (options.comparisonKey) values.push(...series.map(point => Number(point[options.comparisonKey])).filter(Number.isFinite));
  if (!values.length) return;
  const minX = Math.min(...timestamps), maxX = Math.max(...timestamps);
  let minY = Math.min(...values), maxY = Math.max(...values);
  const pad = Math.max((maxY - minY) * .16, options.minPad || 3);
  minY -= pad; maxY += pad;
  const plotWidth = d.width - d.left - d.right, plotHeight = d.height - d.top - d.bottom;
  const sx = value => d.left + ((value - minX) / Math.max(maxX - minX, 1)) * plotWidth;
  const sy = value => d.top + (1 - (value - minY) / Math.max(maxY - minY, 1)) * plotHeight;
  const points = series.map((point, index) => ({data:point,index,x:sx(Number(point.timestamp)),y:sy(Number(point[options.valueKey]))}));
  const ticks = [0,.33,.66,1];
  const grid = ticks.map(ratio => {
    const y = d.top + ratio * plotHeight;
    const value = maxY - ratio * (maxY - minY);
    return `<line class="chart-gridline" x1="${d.left}" y1="${y}" x2="${d.width-d.right}" y2="${y}"/><text class="chart-axis-label" x="${d.left-8}" y="${y+3}" text-anchor="end">${number(value, options.axisDigits ?? 0)}${options.unit || ""}</text>`;
  }).join("");
  const xLabels = [0,.5,1].map(ratio => {
    const x = d.left + ratio * plotWidth;
    const timestamp = minX + ratio * (maxX - minX);
    return `<text class="chart-axis-label" x="${x}" y="${d.height-5}" text-anchor="${ratio === 0 ? "start" : ratio === 1 ? "end" : "middle"}">${dateLabel(timestamp)}</text>`;
  }).join("");
  let secondary = "";
  if (options.secondaryKey) {
    const secondaryValues = series.map(point => Number(point[options.secondaryKey])).filter(Number.isFinite);
    if (secondaryValues.length > 1) {
      let sMin = Math.min(...secondaryValues), sMax = Math.max(...secondaryValues);
      const sPad = Math.max((sMax-sMin)*.12, 1); sMin -= sPad; sMax += sPad;
      const sY = value => d.top + (1-(value-sMin)/Math.max(sMax-sMin,1))*plotHeight;
      const sPoints = series.filter(point => Number.isFinite(Number(point[options.secondaryKey]))).map(point => ({x:sx(Number(point.timestamp)),y:sY(Number(point[options.secondaryKey]))}));
      secondary = `<path class="chart-path temperature" d="${pathFor(sPoints)}"/>${ticks.map(ratio => {const y=d.top+ratio*plotHeight;const value=sMax-ratio*(sMax-sMin);return `<text class="chart-axis-label" x="${d.width-d.right+8}" y="${y+3}" text-anchor="start">${number(value)}°</text>`}).join("")}`;
    }
  }
  let comparison = "";
  if (options.comparisonKey) {
    const comparisonPoints = series
      .filter(point => Number.isFinite(Number(point[options.comparisonKey])))
      .map(point => ({x:sx(Number(point.timestamp)),y:sy(Number(point[options.comparisonKey]))}));
    if (comparisonPoints.length > 1) comparison = `<path class="chart-path adjusted" d="${pathFor(comparisonPoints)}"/>`;
  }
  const gradientId = `gradient-${containerId}`;
  const area = options.area ? `<path class="chart-area" d="${pathFor(points)} L${points.at(-1).x},${d.top+plotHeight} L${points[0].x},${d.top+plotHeight} Z"/>` : "";
  container.innerHTML = `<svg viewBox="0 0 ${d.width} ${d.height}" role="img"><defs><linearGradient id="${gradientId}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#87e4a2" stop-opacity=".25"/><stop offset="1" stop-color="#87e4a2" stop-opacity="0"/></linearGradient></defs>${grid}${xLabels}${area}<path class="chart-path ${options.className}" d="${pathFor(points)}"/>${comparison}${secondary}<line class="chart-crosshair" x1="0" y1="${d.top}" x2="0" y2="${d.top+plotHeight}" visibility="hidden"/>${points.map((point,index)=>`<circle tabindex="0" role="button" aria-label="${esc(options.aria(point.data))}" class="chart-point ${options.className} ${point.data.comparable === false ? "contextual" : ""}" data-index="${index}" cx="${point.x}" cy="${point.y}" r="4"/>`).join("")}</svg>`;
  const tooltip = document.createElement("div");
  tooltip.className = "chart-tooltip";
  tooltip.hidden = true;
  container.appendChild(tooltip);
  const crosshair = container.querySelector(".chart-crosshair");
  function select(index, keep = false) {
    const point = points[index];
    if (!point) return;
    tooltip.innerHTML = options.tooltip(point.data);
    tooltip.hidden = false;
    tooltip.style.left = `${point.x / d.width * 100}%`;
    tooltip.style.top = `${point.y / d.height * 100}%`;
    crosshair.setAttribute("x1", point.x); crosshair.setAttribute("x2", point.x); crosshair.setAttribute("visibility", "visible");
    options.onSelect?.(point.data);
    if (!keep) container.dataset.hovering = "true";
  }
  container.querySelectorAll(".chart-point").forEach(node => {
    const index = Number(node.dataset.index);
    node.addEventListener("mouseenter", () => select(index));
    node.addEventListener("focus", () => select(index));
    node.addEventListener("click", () => select(index, true));
  });
  container.addEventListener("mouseleave", () => { if (container.dataset.pinned !== "true") { tooltip.hidden = true; crosshair.setAttribute("visibility","hidden"); } });
}

function rangeTooltip(point) {
  return `<b>${number(point.range_at_full_km,1)} km al 100 %</b><span>${dateLabel(point.timestamp,true)}</span><span>${number(point.range_km,1)} km a ${number(point.soc)} % de batería</span><span>${point.range_at_reference_temp_km == null ? "Ajuste térmico no disponible" : `${number(point.range_at_reference_temp_km,1)} km ajustados a temperatura de referencia`}</span><span>${point.outside_temp_c == null ? "Temperatura no disponible" : `${number(point.outside_temp_c,1)} °C exterior`} · ${esc(stateLabel(point.shift_state || point.state))}</span><span>${point.comparable ? "✓ Muestra comparable" : "○ Solo contexto"}</span>`;
}

function efficiencyTooltip(point) {
  return `<b>${number(point.wh_per_km)} Wh/km</b><span>${dateLabel(point.timestamp,true)} · ${number(point.distance_km,1)} km</span><span>${number(point.energy_kwh,1)} kWh usados · ${number(point.average_speed_kmh)} km/h</span><span>${point.outside_temp_c == null ? "Temperatura no disponible" : `${number(point.outside_temp_c,1)} °C exterior`}</span>`;
}

function inspectRangePoint(point) {
  const reference = app.trends?.range?.temperature_adjustment?.reference_temp_c;
  $("point-inspector").innerHTML = `<span class="eyebrow">PUNTO SELECCIONADO</span><b>${number(point.range_at_full_km,1)} km al 100 %</b><p>${dateLabel(point.timestamp,true)}</p><div class="point-detail"><div><span>Lectura real</span><b>${number(point.range_km,1)} km a ${number(point.soc)} %</b></div><div><span>Ajustada${reference == null ? "" : ` a ${number(reference,1)} °C`}</span><b>${point.range_at_reference_temp_km == null ? "No disponible" : `${number(point.range_at_reference_temp_km,1)} km`}</b></div><div><span>Temperatura</span><b>${point.outside_temp_c == null ? "No disponible" : `${number(point.outside_temp_c,1)} °C`}</b></div><div><span>Estado</span><b>${esc(stateLabel(point.shift_state || point.state))}</b></div><div><span>Carga</span><b>${esc(stateLabel(point.charging_state))}</b></div><div><span>Firmware</span><b>${esc(point.firmware || "No informado")}</b></div><div class="comparison-badge ${point.comparable ? "" : "context"}">${esc(point.comparison_reason)}</div></div>`;
}

function renderTrends() {
  const trends = app.trends;
  if (!trends) return;
  const ranges = trends.range?.series || [];
  const drives = trends.efficiency?.series || [];
  const charges = trends.charging?.series || [];
  const rangeDelta = trends.range?.delta || {};
  const adjustedDelta = trends.range?.temperature_adjusted_delta || {};
  const adjustment = trends.range?.temperature_adjustment || {};
  const lastRange = ranges.at(-1);
  const comparable = ranges.filter(point => point.comparable);
  const primary = comparable.length >= 2 ? comparable : ranges;

  $("range-current").textContent = lastRange ? `${number(lastRange.range_at_full_km,1)} km` : "— km";
  setDelta($("range-delta"), rangeDelta, "km", true);
  $("range-samples").textContent = `${trends.range?.comparable_samples || 0} comparables · ${ranges.length} totales`;
  $("range-explainer").textContent = adjustment.available ? `${trends.range?.comparable_samples || 0} de ${ranges.length} muestras son comparables. La línea discontinua descuenta la temperatura respecto a ${number(adjustment.reference_temp_c,1)} °C.` : `${trends.range?.comparable_samples || 0} de ${ranges.length} muestras cumplen las condiciones de comparación.`;
  $("efficiency-current").textContent = trends.efficiency?.average_wh_per_km == null ? "— Wh/km" : `${number(trends.efficiency.average_wh_per_km)} Wh/km`;
  setDelta($("efficiency-delta"), trends.efficiency?.delta || {}, "Wh/km", false);
  $("drive-count").textContent = `${drives.length} viajes`;
  $("efficiency-samples").textContent = `${drives.length} muestras`;

  const rangeChartOptions = {valueKey:"range_at_full_km",comparisonKey:"range_at_reference_temp_km",secondaryKey:"outside_temp_c",className:"range",unit:" km",minPad:3,area:true,aria:point=>`${number(point.range_at_full_km,1)} kilómetros, ${dateLabel(point.timestamp)}`,tooltip:rangeTooltip};
  renderChart("range-chart", ranges, rangeChartOptions);
  renderChart("history-chart", ranges, {...rangeChartOptions,onSelect:inspectRangePoint});
  renderChart("efficiency-chart", drives, {valueKey:"wh_per_km",secondaryKey:"outside_temp_c",className:"efficiency",unit:"",minPad:8,aria:point=>`${number(point.wh_per_km)} vatios hora por kilómetro, ${dateLabel(point.timestamp)}`,tooltip:efficiencyTooltip});

  if (primary.length) {
    $("history-start").textContent = `${number(primary[0].range_at_full_km,1)} km`;
    $("history-end").textContent = `${number(primary.at(-1).range_at_full_km,1)} km`;
  } else { $("history-start").textContent = "—"; $("history-end").textContent = "—"; }
  $("history-change").textContent = rangeDelta.absolute == null ? "Aún no hay suficientes muestras comparables." : `${rangeDelta.absolute > 0 ? "+" : ""}${number(rangeDelta.absolute,1)} km observados (${rangeDelta.percent > 0 ? "+" : ""}${number(rangeDelta.percent,1)} %)${adjustedDelta.absolute == null ? "" : ` · ${adjustedDelta.absolute > 0 ? "+" : ""}${number(adjustedDelta.absolute,1)} km tras ajustar temperatura`}.`;
  if (ranges.length) inspectRangePoint(ranges.at(-1));
  renderRelation(trends.range?.temperature_relation || {}, adjustment, trends.range?.comparable_samples || 0);
  renderHistoryTable(ranges);
  renderCharges(trends.charging || {});
  renderStandby(trends.standby || {});
}

function setDelta(node, delta, unit, lowerIsBetter) {
  if (delta?.absolute == null) { node.textContent = "Sin tendencia"; node.className = "neutral-chip"; return; }
  const sign = delta.absolute > 0 ? "+" : "";
  node.textContent = `${sign}${number(delta.absolute,1)} ${unit} · ${sign}${number(delta.percent,1)} %`;
  const positive = lowerIsBetter ? delta.absolute >= 0 : delta.absolute <= 0;
  node.className = positive ? "up" : "down";
}

function renderRelation(relation, adjustment, comparableCount) {
  const r = relation.pearson_r;
  if (adjustment?.available) {
    const slope = adjustment.km_per_c;
    $("temperature-relation").textContent = `${slope > 0 ? "+" : ""}${number(slope,2)} km por °C`;
    $("temperature-relation-copy").textContent = `Efecto descriptivo estimado al separar el paso del tiempo, usando ${number(adjustment.reference_temp_c,1)} °C como referencia (R² ${number(adjustment.r_squared,2)}). No demuestra causalidad.`;
  } else if (r == null) {
    $("temperature-relation").textContent = "Aún sin calcular";
    $("temperature-relation-copy").textContent = `Hay ${relation.samples || 0} muestras comparables con temperatura; hacen falta al menos cinco.`;
  } else {
    const strength = Math.abs(r) >= .7 ? "fuerte" : Math.abs(r) >= .4 ? "moderada" : "débil";
    $("temperature-relation").textContent = `Relación ${strength} · r = ${number(r,2)}`;
    $("temperature-relation-copy").textContent = `${r > 0 ? "En estas muestras, las temperaturas altas coinciden con más autonomía." : "En estas muestras, las temperaturas altas coinciden con menos autonomía."} El tiempo y otros factores pueden confundir la relación; no demuestra causalidad.`;
  }
  $("trend-quality").textContent = comparableCount >= 20 ? "Base consistente" : comparableCount >= 5 ? "Base inicial" : "Datos insuficientes";
  $("trend-quality-copy").textContent = `${comparableCount} muestras cumplen SOC, reposo y consumo bajo. Las demás permanecen visibles solo como contexto.`;
}

function renderHistoryTable(series) {
  $("history-table").innerHTML = [...series].reverse().slice(0, 80).map(point => `<tr><td>${dateLabel(point.timestamp,true)}</td><td>${number(point.range_at_full_km,1)} km</td><td>${point.range_at_reference_temp_km == null ? "—" : `${number(point.range_at_reference_temp_km,1)} km`}</td><td>${number(point.soc)} %</td><td>${point.outside_temp_c == null ? "—" : `${number(point.outside_temp_c,1)} °C`}</td><td>${esc(stateLabel(point.shift_state || point.state))}</td><td class="table-use ${point.comparable ? "" : "context"}">${point.comparable ? "Comparable" : "Solo contexto"}</td></tr>`).join("") || `<tr><td colspan="7">Aún no hay mediciones históricas disponibles.</td></tr>`;
}

function localizedChargeCopy(charging) {
  if (app.language === "es") return {
    interpretation: charging.interpretation,
    method: charging.method,
    reason: item => item.comparison_reason,
  };
  const anomalies = (charging.anomalies || []).length;
  const enough = Object.keys(charging.outlier_thresholds_percent || {}).length > 0;
  const copy = {
    ca: {
      interpretation: anomalies ? `${number(anomalies)} ${anomalies === 1 ? "sessió atípica" : "sessions atípiques"} de transferència d'energia davant de l'historial del mateix tipus; no demostra una avaria del cotxe.` : enough ? "No s'ha detectat una transferència d'energia atípica amb la base comparable disponible." : "Encara no hi ha cinc sessions comparables del mateix tipus; els valors es mantenen descriptius.",
      method:"Compara l'energia afegida amb la utilitzada i separa Supercharger d'altres punts. Amb cinc o més sessions comparables del mateix grup, detecta valors baixos amb el criteri estadístic individual.",
      comparable:"Comparable amb sessions del mateix tipus", context:"Només context: dades insuficients per comparar",
    },
    eu: {
      interpretation: anomalies ? `${number(anomalies)} energia-transferentziako ${anomalies === 1 ? "saio atipiko" : "saio atipiko"} mota bereko historiaren aldean; ez du autoaren matxura frogatzen.` : enough ? "Ez da energia-transferentzia atipikorik hauteman eskuragarri dagoen oinarri konparagarriarekin." : "Oraindik ez daude mota bereko bost saio konparagarri; balioak deskribatzaileak dira.",
      method:"Gehitutako energia erabilitakoarekin alderatzen du eta Supercharger beste puntuetatik bereizten du. Talde bereko bost saio konparagarri edo gehiagorekin, balio baxuak irizpide estatistiko indibidualaren bidez hautematen ditu.",
      comparable:"Mota bereko saioekin alderagarria", context:"Testuingurua bakarrik: alderatzeko datu nahikorik ez",
    },
    gl: {
      interpretation: anomalies ? `${number(anomalies)} ${anomalies === 1 ? "sesión atípica" : "sesións atípicas"} de transferencia de enerxía fronte ao historial do mesmo tipo; non demostra unha avaría do coche.` : enough ? "Non se detectou unha transferencia de enerxía atípica coa base comparable dispoñible." : "Aínda non hai cinco sesións comparables do mesmo tipo; os valores seguen sendo descritivos.",
      method:"Compara a enerxía engadida coa usada e separa Supercharger doutros puntos. Con cinco ou máis sesións comparables do mesmo grupo detecta valores baixos mediante un criterio estatístico individual.",
      comparable:"Comparable con sesións do mesmo tipo", context:"Só contexto: datos insuficientes para comparar",
    },
    en: {
      interpretation: anomalies ? `${number(anomalies)} unusual energy-transfer ${anomalies === 1 ? "session" : "sessions"} compared with the history of the same type; this does not prove a fault in the car.` : enough ? "No unusual energy transfer was detected with the available comparable baseline." : "There are not yet five comparable sessions of the same type; values remain descriptive.",
      method:"Compares energy added with energy used and separates Supercharger from other charge points. With five or more comparable sessions in the same group, it detects low values using an individual statistical criterion.",
      comparable:"Comparable with sessions of the same type", context:"Context only: insufficient data for comparison",
    },
  }[app.language];
  return {...copy, reason:item => item.comparable ? copy.comparable : copy.context};
}

function localizedStandbyCopy(standby) {
  if (app.language === "es") return {interpretation:standby.interpretation, method:standby.method, reason:item => item.comparison_reason};
  const anomalies = (standby.anomalies || []).length;
  const enough = Number(standby.comparable_sessions || 0) >= 5;
  const copy = {
    ca: {interpretation:anomalies ? `${number(anomalies)} ${anomalies === 1 ? "sessió atípica" : "sessions atípiques"} davant de l'historial individual; no demostra una avaria.` : enough ? "No s'ha detectat cap sessió atípica amb la base comparable disponible." : "Encara no hi ha cinc repòs comparables; els valors es mantenen descriptius.", method:"Compara només repòs d'almenys sis hores sense climatització ni Sentry publicats. Amb cinc o més sessions utilitza un criteri estadístic del vehicle mateix.", comparable:"Almenys 6 h sense climatització ni Sentry publicats", context:"Contextual: condicions no comparables"},
    eu: {interpretation:anomalies ? `${number(anomalies)} ${anomalies === 1 ? "saio atipiko" : "saio atipiko"} banakako historiaren aldean; ez du matxura frogatzen.` : enough ? "Ez da saio atipikorik hauteman eskuragarri dagoen oinarri konparagarriarekin." : "Oraindik ez daude bost atsedenaldi konparagarri; balioak deskribatzaileak dira.", method:"Gutxienez sei orduko atsedenaldiak soilik alderatzen ditu, klimatizazio edo Sentry argitaraturik gabe. Bost saio edo gehiagorekin ibilgailuaren irizpide estatistikoa erabiltzen du.", comparable:"Gutxienez 6 h klimatizaziorik edo Sentryrik gabe", context:"Testuingurua: baldintza ez-konparagarriak"},
    gl: {interpretation:anomalies ? `${number(anomalies)} ${anomalies === 1 ? "sesión atípica" : "sesións atípicas"} fronte ao historial individual; non demostra unha avaría.` : enough ? "Non se detectou ningunha sesión atípica coa base comparable dispoñible." : "Aínda non hai cinco repousos comparables; os valores seguen sendo descritivos.", method:"Compara só repousos de polo menos seis horas sen climatización nin Sentry publicados. Con cinco ou máis sesións usa un criterio estatístico do propio vehículo.", comparable:"Polo menos 6 h sen climatización nin Sentry publicados", context:"Contextual: condicións non comparables"},
    en: {interpretation:anomalies ? `${number(anomalies)} unusual ${anomalies === 1 ? "session" : "sessions"} compared with the car's own history; this does not prove a fault.` : enough ? "No unusual session was detected with the available comparable baseline." : "There are not yet five comparable idle periods; values remain descriptive.", method:"Compares only idle periods of at least six hours with no reported climate control or Sentry use. With five or more sessions it uses the vehicle's own statistical criterion.", comparable:"At least 6 h with no reported climate control or Sentry", context:"Context only: conditions are not comparable"},
  }[app.language];
  return {...copy, reason:item => item.comparable ? copy.comparable : copy.context};
}

function renderCharges(charging) {
  const series = charging.series || [];
  const copy = localizedChargeCopy(charging);
  $("charge-session-count").textContent = `${series.length} sesiones`;
  $("charge-energy-total").textContent = series.length ? `${number(charging.total_energy_added_kwh,1)} kWh añadidos durante el periodo.` : "Sin energía registrada.";
  $("charge-typical").textContent = charging.median_transfer_efficiency_percent == null ? "—" : `${number(charging.median_transfer_efficiency_percent,1)} %`;
  $("charge-loss").textContent = `${number(charging.total_loss_kwh || 0,1)} kWh`;
  $("charge-anomalies").textContent = number((charging.anomalies || []).length);
  $("charge-comparable").textContent = `${number(charging.comparable_sessions || 0)} / ${number(charging.sessions || 0)}`;
  $("charge-interpretation").textContent = copy.interpretation || "Sin base suficiente para comparar";
  $("charge-method-copy").textContent = copy.method || "Se necesitan sesiones completas registradas por Tessie.";
  $("charge-sessions").innerHTML = [...series].reverse().slice(0,30).map(item => {
    const duration = item.duration_seconds > 0 ? `${Math.floor(item.duration_seconds/3600)} h ${Math.round((item.duration_seconds%3600)/60)} min` : "Duración no disponible";
    const tone = item.outlier ? "outlier" : item.comparable ? "comparable" : "context";
    const source = item.is_supercharger === true ? "SUPERCHARGER" : item.is_supercharger === false ? "OTRO PUNTO" : "TIPO NO PUBLICADO";
    return `<article class="charge-session ${tone}"><time>${dateLabel(item.started_at,true)}</time><div><small>${source}${item.outlier ? " · ATÍPICA" : ""}</small><b>${number(item.start_soc)} → ${number(item.end_soc)} %</b><span>${duration}</span></div><div><small>BALANCE</small><b>${item.energy_added_kwh == null ? "—" : `${number(item.energy_added_kwh,1)} kWh`} / ${item.energy_used_kwh == null ? "—" : `${number(item.energy_used_kwh,1)} kWh`}</b><span>añadida / usada</span></div><div><small>TRANSFERENCIA</small><b>${item.transfer_efficiency_percent == null ? "—" : `${number(item.transfer_efficiency_percent,1)} %`}</b><span>${item.loss_kwh == null ? "Pérdida no disponible" : `${number(item.loss_kwh,1)} kWh de diferencia`}</span></div><div><small>POTENCIA MEDIA</small><b>${item.average_input_kw == null ? "—" : `${number(item.average_input_kw,1)} kW`}</b><span>${esc(copy.reason(item))}</span></div></article>`;
  }).join("") || `<div class="chart-empty">No hay sesiones de carga en este periodo.</div>`;
}

function renderStandby(standby) {
  const series = standby.series || [];
  const copy = localizedStandbyCopy(standby);
  $("standby-sessions").textContent = number(standby.sessions || 0);
  $("standby-comparable").textContent = `${number(standby.comparable_sessions || 0)} comparables`;
  $("standby-hours").textContent = `${number(standby.total_hours || 0, 1)} h`;
  $("standby-rate").textContent = standby.median_comparable_drop_per_day == null ? "—" : `${number(standby.median_comparable_drop_per_day, 2)} %`;
  $("standby-anomalies").textContent = number((standby.anomalies || []).length);
  $("standby-interpretation").textContent = copy.interpretation || "Sin base suficiente para comparar";
  $("standby-method-copy").textContent = copy.method || "Se necesitan periodos de inactividad registrados por Tessie.";
  $("standby-list").innerHTML = [...series].reverse().slice(0, 60).map(item => {
    const contexts = [];
    if (item.climate_fraction != null) contexts.push(`Clima ${number(item.climate_fraction * 100)} %`);
    if (item.sentry_fraction != null) contexts.push(`Sentry ${number(item.sentry_fraction * 100)} %`);
    const tone = item.outlier ? "outlier" : item.comparable ? "comparable" : "context";
    const state = item.outlier ? "ATÍPICA PARA ESTE COCHE" : item.comparable ? "COMPARABLE" : "SOLO CONTEXTO";
    return `<article class="standby-session ${tone}"><time>${dateLabel(item.started_at,true)}</time><div><span>${state}</span><b>${number(item.duration_hours,1)} h en reposo</b><p>${esc(copy.reason(item))}</p></div><div><span>BATERÍA</span><b>${item.battery_drop_percent == null ? "—" : `${number(item.battery_drop_percent,1)} %`}</b><small>${item.drop_percent_per_day == null ? "Sin tasa" : `${number(item.drop_percent_per_day,2)} % por 24 h`}</small></div><div><span>ENERGÍA</span><b>${item.energy_used_kwh == null ? "—" : `${number(item.energy_used_kwh,2)} kWh`}</b><small>${esc(contexts.join(" · ") || "Sin cargas auxiliares publicadas")}</small></div></article>`;
  }).join("") || `<div class="chart-empty">No hay periodos de inactividad en este intervalo.</div>`;
}

function renderCapabilities() {
  const features = app.profile?.features || [];
  const counts = app.profile?.counts || {};
  $("confirmed-count").textContent = counts.confirmed || 0;
  $("unsupported-count").textContent = counts.unsupported || 0;
  $("unknown-count").textContent = (counts.indeterminate || 0) + (counts.pending || 0);
  $("capability-list").innerHTML = features.map(item => {
    const symbol = item.status === "confirmed" ? "✓" : item.status === "unsupported" ? "×" : "?";
    const label = item.status === "confirmed" ? "Confirmada" : item.status === "unsupported" ? "No compatible" : item.status === "pending" ? "Pendiente" : "Sin determinar";
    return `<article class="capability-row"><span class="capability-status ${esc(item.status)}">${symbol}</span><div><b>${esc(item.label)}</b><small>${esc(item.reason)}</small></div><em>${label}</em></article>`;
  }).join("");
}

async function loadAll() {
  setLoading();
  try {
    app.health = await api("/api/health");
    setModeUI();
    if (!app.health.connected) {
      renderDisconnected();
      return;
    }
    const vehiclePayload = await api("/api/vehicles");
    app.vehicles = vehiclePayload.results || [];
    app.vin = app.vehicles[0]?.vin || null;
    if (!app.vin) throw new Error("La cuenta de Tessie no tiene vehículos disponibles.");
    const [overview, trendPayload] = await Promise.all([
      api(`/api/vehicle/${encodeURIComponent(app.vin)}/overview`),
      api(`/api/vehicle/${encodeURIComponent(app.vin)}/trends?days=${app.days}`),
    ]);
    app.overview = overview;
    app.profile = overview.capability_profile;
    app.trends = trendPayload.trends;
    renderVehicleIdentity();
    applyCapabilityLayout();
    renderOverview();
    renderTrends();
    renderCapabilities();
  } catch (error) {
    toast(error.message, true);
    $("status-title").textContent = "No se pudieron leer los datos.";
    $("status-copy").textContent = error.message;
  } finally { setReady(); translateInterfaceText(); }
}

function renderDisconnected() {
  app.vehicles=[];app.vin=null;app.overview=null;app.profile=null;app.trends=null;
  $("vehicle-name").textContent = "Sin vehículo";
  $("vehicle-subtitle").textContent = "Conecta Tessie";
  $("status-title").textContent = "Conecta tu coche real.";
  $("status-copy").textContent = "El token permanecerá en el servidor local y no formará parte del histórico ni de las respuestas del asistente.";
  $("finding-grid").innerHTML = `<article class="finding neutral"><span class="finding-icon">1</span><div><b>Genera un token en Tessie</b><p>Puede ser de solo lectura durante la fase de diagnóstico.</p><small>CONEXIÓN</small></div></article><article class="finding neutral"><span class="finding-icon">2</span><div><b>Valídalo en Guardián</b><p>La API confirmará qué vehículos están disponibles.</p><small>VALIDACIÓN</small></div></article><article class="finding neutral"><span class="finding-icon">3</span><div><b>Perfil automático</b><p>La interfaz conservará solo las funciones aplicables a tu unidad.</p><small>ADAPTACIÓN</small></div></article>`;
  translateInterfaceText();
}

async function refreshTrends(days) {
  app.days = days;
  $$(`[data-days]`).forEach(button=>button.classList.toggle("active",Number(button.dataset.days)===days));
  $$(`[data-period-select]`).forEach(select=>select.value=String(days));
  if (!app.vin) return;
  try {
    const payload = await api(`/api/vehicle/${encodeURIComponent(app.vin)}/trends?days=${days}`);
    app.trends = payload.trends;
    renderTrends();
  } catch (error) { toast(error.message,true); }
}

async function connectReal(event) {
  if (event.submitter?.value === "cancel") return;
  event.preventDefault();
  const token = $("token-input").value.trim();
  if (!token) { $("connect-status").className="form-status error";$("connect-status").textContent="Pega primero el token de Tessie.";return; }
  const button = $("submit-connection");
  button.disabled=true;$("connect-status").className="form-status";$("connect-status").textContent="Validando con Tessie…";
  try {
    const remember = $("remember-connection").checked;
    await api("/api/connection", {method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({token,remember})});
    $("token-input").value="";
    $("connect-status").className="form-status success";$("connect-status").textContent="Vehículo conectado.";
    window.setTimeout(()=>$("connect-dialog").close(),350);
    await loadAll();
    toast(app.health?.token_storage === "windows_encrypted_file" ? "Coche real conectado de forma permanente en este PC." : "Coche real conectado para esta sesión.");
  } catch (error) {
    $("connect-status").className="form-status error";
    $("connect-status").textContent=error.message + (error.retryable ? " Puedes pulsar de nuevo sin generar otro token." : "");
  } finally {button.disabled=false;}
}

async function connectionButton() {
  if (app.health?.mode !== "real") {
    $("connect-status").textContent="";$("token-input").value="";$("connect-dialog").showModal();$("token-input").focus();return;
  }
  if (!app.disconnectArmed) {
    app.disconnectArmed=true;
    $("connect-button").querySelector("span:last-child").textContent="Pulsa otra vez para desconectar";
    window.setTimeout(()=>{app.disconnectArmed=false;setModeUI()},4000);
    return;
  }
  try { await api("/api/connection",{method:"DELETE"}); app.disconnectArmed=false; await loadAll(); toast("Coche real desconectado; el token se ha olvidado."); }
  catch(error){toast(error.message,true)}
}

// The KnightCorp OS app (and the car, which draws the app's page) downloads nothing by itself; from 1.0.22 on it
// saves the file in the phone's Downloads and shows a notification that opens it.
const enApp = () => Boolean(window.PrexAndroid);

function base64De(blob) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result).split(",")[1] || "");
    reader.onerror = () => reject(reader.error);
    reader.readAsDataURL(blob);
  });
}

async function guardarEnMovil(nombre, blob) {
  if (typeof window.PrexAndroid.guardarArchivo !== "function") {
    return toast("Esta versión de la app no puede guardar archivos. Instala KnightCorp OS 1.0.22 o posterior.", true);
  }
  if (!window.PrexAndroid.guardarArchivo(nombre, await base64De(blob))) return toast("El móvil no ha podido guardar el archivo.", true);
  toast(`Guardado en Descargas del móvil: ${nombre}. Ábrelo desde la notificación del móvil.`);
}

function exportCsv() {
  const series = app.trends?.range?.series || [];
  if (!series.length) return toast("No hay datos que exportar.",true);
  const rows = [["fecha","autonomia_km_al_100","autonomia_ajustada_temperatura_km","autonomia_observada_km","soc","temperatura_exterior_c","estado","comparable"],...series.map(point=>[new Date(point.timestamp*1000).toISOString(),point.range_at_full_km,point.range_at_reference_temp_km??"",point.range_km,point.soc,point.outside_temp_c??"",point.shift_state||point.state||"",point.comparable])];
  const csv = rows.map(row=>row.map(value=>`"${String(value).replaceAll('"','""')}"`).join(",")).join("\n");
  const blob = new Blob([csv],{type:"text/csv;charset=utf-8"});
  const day = new Date().toISOString().slice(0,10);
  if (enApp()) return guardarEnMovil(`guardian-autonomia-${app.days}d-${day}.csv`, blob).catch(() => toast("El móvil no ha podido guardar el archivo.", true));
  const url=URL.createObjectURL(blob);
  const link=document.createElement("a");link.href=url;link.download=`guardian-${app.vin}-${app.days}d.csv`;link.click();URL.revokeObjectURL(url);
}

async function downloadReport() {
  if (!app.vin) return toast("Conecta o carga un vehículo antes de generar el informe.", true);
  const url = `/api/vehicle/${encodeURIComponent(app.vin)}/report.pdf`;
  if (enApp()) {
    const button = $("report-button");
    if (button.disabled) return;
    button.disabled = true;
    toast("Preparando el informe. Tarda unos segundos…");
    try {
      const response = await fetch(url, {cache:"no-store"});
      if (!response.ok || !(response.headers.get("Content-Type") || "").includes("pdf")) throw new Error("report");
      await guardarEnMovil(`guardian-${new Date().toISOString().slice(0,10)}.pdf`, await response.blob());
    } catch { toast("No se ha podido preparar el informe. Prueba otra vez.", true); }
    finally { button.disabled = false; }
    return;
  }
  const link = document.createElement("a");
  link.href = url;
  link.download = `guardian-${app.vin}.pdf`;
  document.body.appendChild(link);
  link.click();
  link.remove();
  toast("Preparando el informe diagnóstico en PDF.");
}

function bindEvents() {
  $$(`[data-view-target]`).forEach(button=>button.addEventListener("click",()=>showView(button.dataset.viewTarget)));
  $$(`[data-dismiss]`).forEach(button=>button.addEventListener("click",()=>$(button.dataset.dismiss).classList.add("hidden")));
  $$(`[data-days]`).forEach(button=>button.addEventListener("click",()=>refreshTrends(Number(button.dataset.days))));
  $$(`[data-period-select]`).forEach(select=>select.addEventListener("change",()=>refreshTrends(Number(select.value))));
  $("refresh-button").addEventListener("click",loadAll);
  $("theme-toggle").addEventListener("click",toggleTheme);
  $("language-select")?.addEventListener("change", event => setLanguage(event.target.value));
  $("connect-button").addEventListener("click",connectionButton);
  $("connect-form").addEventListener("submit",connectReal);
  $("export-button").addEventListener("click",exportCsv);
  $("report-button").addEventListener("click",downloadReport);
  [$("connect-dialog")].forEach(dialog=>dialog.addEventListener("click",event=>{if(event.target===dialog)dialog.close()}));
}

restoreLanguage();
restoreTheme();
bindEvents();
showView(location.hash.slice(1) || "resumen");
loadAll();
