import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:performance_flutter/main.dart' as app;

void main() {
  testWidgets('restore per-row cursor and coalesce hero updates', (
    tester,
  ) async {
    app.main();
    await tester.pumpAndSettle();
    for (final k in [
      LogicalKeyboardKey.arrowRight,
      LogicalKeyboardKey.arrowDown,
      LogicalKeyboardKey.arrowUp,
    ]) {
      await tester.sendKeyEvent(k);
      await tester.pump();
    }
    expect(find.text('Horizon  1'), findsOneWidget);
    await tester.pumpAndSettle();
    expect(find.text('Horizon  2'), findsOneWidget);
  });
}
