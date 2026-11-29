# Control remoto para Android

## Instalar y conectar

1. En un teléfono con Android 8.0 o posterior, abre el [APK de Control remoto](https://github.com/betoxgames/FireTV-Controller/releases/download/android-v1.0.1/Control-Remoto-Android.apk) que descargaste y, si Android lo solicita, permite instalar aplicaciones desde el gestor de archivos o navegador que usaste. [Ayuda de Android](https://support.google.com/android/answer/9457058?hl=es)
2. Conecta el teléfono y el Fire TV a la misma red. En el Fire TV con Fire OS, activa **Depuración ADB** en **Configuración → Mi Fire TV → Opciones para desarrolladores**. Si ese menú está oculto, entra en **Acerca de**, selecciona el nombre del dispositivo y pulsa OK siete veces. La IPv4 aparece en **Acerca de → Red**. [Conexión ADB en Fire TV](https://developer.amazon.com/docs/fire-tv/connecting-adb-to-device)
3. Abre **Control remoto**, toca **Configurar**, escribe la IPv4 y deja el puerto **5555** salvo que uses otro. Toca **Conectar**. Con el mando físico, acepta el aviso de depuración que aparece en la TV. Puedes marcar **Permitir siempre** para conservar la autorización.
4. Para escribir, abre un campo en la TV y toca **Escribir** en el teléfono. Los espacios, correcciones y borrados se aplican a lo que escribas en esa sesión. Pulsa **Terminar** o **Listo** en el teclado para volver al mando sin seleccionar nada en la TV.

La escritura usa los mismos caracteres de entrada que la versión de macOS. Las letras acentuadas se envían sin acento y algunos campos pueden ignorar las teclas inyectadas. El encendido depende de que el Fire TV siga accesible por ADB durante el reposo. Los modelos con Vega OS usan VDA. [Versiones de Fire OS](https://developer.amazon.com/docs/fire-tv/fire-os-overview) · [Modo desarrollador de Vega OS](https://developer.amazon.com/docs/vega/latest/developer-mode)

## Implementación

La versión de macOS mantiene un proceso ADB local y carga `DeviceHelper/FastRemote.jar` para reutilizar el proceso de entrada de la TV. Android implementa el transporte TCP de ADB directamente y reutiliza ese mismo JAR cuando Fire OS lo admite. Si el auxiliar no arranca, se conserva un shell autorizado para enviar los comandos de entrada del sistema. La latencia mide la ida y vuelta del último comando o comprobación. [Protocolo ADB de Android](https://android.googlesource.com/platform/packages/modules/adb/+/refs/heads/android14-release/protocol.txt)

Android conserva una conexión TCP mientras el mando está en primer plano. Comprueba el enlace cuando queda inactivo, reintenta con espera progresiva y cierra el socket al salir. Despierta el Fire TV al establecer la primera conexión de cada apertura. La consulta de energía distingue reposo y encendido antes de alternarlos. Un corte invalida la escritura en curso para evitar reenviar un cambio que pudo haber llegado.

La dirección y el puerto se guardan en las preferencias privadas del teléfono. La identidad de autorización se genera en Android Keystore. El APK no incluye valores de conexión personales ni la clave de firma.

## Compilar y probar

Usa JDK 17, Android SDK Platform 36 y Build Tools 36.0.0. El almacén de firma debe tener el alias `control-remoto`. La ruta predeterminada es `~/.android/control-remoto-release.p12`.

```bash
ANDROID_SDK_ROOT=/ruta/al/sdk JAVA_HOME=/ruta/al/jdk ./Android/build.sh
```

La salida predeterminada es `dist/Control-Remoto-Android.apk`. El script admite una ruta de salida, `SIGNING_KEYSTORE` y `SIGNING_PASSWORD_FILE` como opciones. Mantén el mismo almacén para firmar futuras actualizaciones.

La prueba de interfaz usa un emulador Android desechable y un simulador ADB local en el puerto 15555. Instala el APK y borra los datos de la app en el emulador seleccionado para comprobar la autorización inicial.

```bash
TEST_ANDROID_SERIAL=emulator-5554 python3 Android/tests/emulator_remote.py
```
