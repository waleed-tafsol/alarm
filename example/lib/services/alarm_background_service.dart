import 'dart:async';
import 'dart:ui';

import 'package:alarm/alarm.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_background_service/flutter_background_service.dart';
import 'package:flutter_background_service_android/flutter_background_service_android.dart';
import 'package:flutter_local_notifications/flutter_local_notifications.dart';
import 'package:logging/logging.dart';

final _log = Logger('AlarmBackgroundService');

class AlarmBackgroundService {
  static const String alarmIdKey = 'alarmId';
  static const String alarmSettingsKey = 'alarmSettings';

  static Future<void> initialize() async {
    // Initialize local notifications first to create the channel
    final flutterLocalNotificationsPlugin = FlutterLocalNotificationsPlugin();
    const androidSettings =
        AndroidInitializationSettings('@mipmap/ic_launcher');
    const iosSettings = DarwinInitializationSettings();
    const initSettings = InitializationSettings(
      android: androidSettings,
      iOS: iosSettings,
    );

    await flutterLocalNotificationsPlugin.initialize(initSettings);

    // Create notification channel for background service
    const androidChannel = AndroidNotificationChannel(
      'alarm_background_service',
      'Alarm Notifications',
      description: 'Notifications for alarm events',
      importance: Importance.low, // Low importance for background service
      playSound: false,
    );

    await flutterLocalNotificationsPlugin
        .resolvePlatformSpecificImplementation<
            AndroidFlutterLocalNotificationsPlugin>()
        ?.createNotificationChannel(androidChannel);

    final service = FlutterBackgroundService();

    await service.configure(
      androidConfiguration: AndroidConfiguration(
        onStart: onStart,
        autoStart: false,
        isForegroundMode:
            false, // Start as background, switch to foreground when needed
        notificationChannelId: 'alarm_background_service',
        initialNotificationTitle: 'Alarm Service',
        initialNotificationContent: 'Alarm service is running',
        foregroundServiceNotificationId: 888,
      ),
      iosConfiguration: IosConfiguration(
        autoStart: false,
        onForeground: onStart,
        onBackground: onIosBackground,
      ),
    );
  }

  @pragma('vm:entry-point')
  static Future<bool> onIosBackground(ServiceInstance service) async {
    WidgetsFlutterBinding.ensureInitialized();
    DartPluginRegistrant.ensureInitialized();
    return true;
  }

  @pragma('vm:entry-point')
  static void onStart(ServiceInstance service) async {
    DartPluginRegistrant.ensureInitialized();

    if (service is AndroidServiceInstance) {
      service.on('setAsForeground').listen((event) {
        service.setAsForegroundService();
      });

      service.on('setAsBackground').listen((event) {
        service.setAsBackgroundService();
      });
    }

    service.on('stopService').listen((event) {
      service.stopSelf();
    });

    // Listen for alarm triggers from Alarm.ringing stream
    // This is triggered when AlarmPlugin.alarmTriggerApi?.alarmRang() is called
    Alarm.ringing.listen((alarmSet) async {
      if (alarmSet.alarms.isNotEmpty) {
        for (final alarm in alarmSet.alarms) {
          _log.info('Background service detected ringing alarm: ${alarm.id}');
          await showAlarmNotification(alarm.id, '');
        }
      }
    });

    // Also listen for direct invocations
    service.on('showAlarm').listen((event) async {
      if (event != null) {
        final alarmId = event[alarmIdKey] as int?;
        if (alarmId != null) {
          _log.info(
              'Background service received direct alarm trigger for id: $alarmId');
          await showAlarmNotification(alarmId, '');
        }
      }
    });

    // Keep service alive
    Timer.periodic(const Duration(seconds: 1), (timer) async {
      if (service is AndroidServiceInstance) {
        if (await service.isForegroundService()) {
          // Service is running
        }
      }
    });
  }

  static Future<void> showAlarmNotification(
      int alarmId, String alarmSettingsJson) async {
    try {
      _log.info('Showing alarm notification for id: $alarmId');

      // Get the alarm from storage
      final alarms = await Alarm.getAlarms();
      final alarm = alarms.firstWhere(
        (a) => a.id == alarmId,
        orElse: () => throw Exception('Alarm not found with id: $alarmId'),
      );

      _log.info('Found alarm: ${alarm.notificationSettings.title}');

      // Initialize notifications (should already be initialized, but ensure it)
      final flutterLocalNotificationsPlugin = FlutterLocalNotificationsPlugin();

      // Create high importance channel for alarm notifications
      const alarmChannel = AndroidNotificationChannel(
        'alarm_notifications',
        'Alarm Notifications',
        description: 'Notifications for alarm events',
        importance: Importance.high,
        playSound: false,
      );

      await flutterLocalNotificationsPlugin
          .resolvePlatformSpecificImplementation<
              AndroidFlutterLocalNotificationsPlugin>()
          ?.createNotificationChannel(alarmChannel);

      // Show notification
      const androidDetails = AndroidNotificationDetails(
        'alarm_notifications', // Use separate channel for alarm notifications
        'Alarm Notifications',
        channelDescription: 'Notifications for alarm events',
        importance: Importance.high,
        priority: Priority.high,
        category: AndroidNotificationCategory.alarm,
        ongoing: true,
        autoCancel: false,
        fullScreenIntent: true,
        playSound: false,
      );

      const iosDetails = DarwinNotificationDetails(
        presentAlert: true,
        presentBadge: true,
        presentSound: false,
      );

      const notificationDetails = NotificationDetails(
        android: androidDetails,
        iOS: iosDetails,
      );

      await flutterLocalNotificationsPlugin.show(
        alarmId,
        alarm.notificationSettings.title,
        alarm.notificationSettings.body,
        notificationDetails,
      );

      _log.info('Alarm notification shown for id: $alarmId');
    } catch (e, stackTrace) {
      _log.severe('Error showing alarm notification: $e', e, stackTrace);
    }
  }

  static Future<void> startService() async {
    final service = FlutterBackgroundService();
    await service.startService();
  }

  static void invokeShowAlarm(int alarmId, String alarmSettingsJson) {
    final service = FlutterBackgroundService();
    service.invoke(
      'showAlarm',
      {
        alarmIdKey: alarmId,
        alarmSettingsKey: alarmSettingsJson,
      },
    );
  }
}
