import 'dart:async';
import 'package:flutter/widgets.dart';
import 'package:flutter/services.dart';

void main() => runApp(
  const Directionality(textDirection: TextDirection.ltr, child: Home()),
);

class Home extends StatefulWidget {
  const Home({super.key});
  @override
  State<Home> createState() => _Home();
}

class _Home extends State<Home> {
  int row = 0, hero = 0;
  final cols = List.filled(24, 0);
  Timer? pending;
  @override
  void dispose() {
    pending?.cancel();
    super.dispose();
  }

  KeyEventResult move(FocusNode node, KeyEvent event) {
    if (event is KeyUpEvent) return KeyEventResult.ignored;
    final key = event.logicalKey;
    if (key == LogicalKeyboardKey.arrowLeft) {
      cols[row] = (cols[row] - 1).clamp(0, 39);
    } else if (key == LogicalKeyboardKey.arrowRight) {
      cols[row] = (cols[row] + 1).clamp(0, 39);
    } else if (key == LogicalKeyboardKey.arrowUp) {
      row = (row - 1).clamp(0, 23);
    } else if (key == LogicalKeyboardKey.arrowDown) {
      row = (row + 1).clamp(0, 23);
    } else {
      return KeyEventResult.ignored;
    }
    setState(() {});
    final id = row * 40 + cols[row];
    pending?.cancel();
    pending = Timer(const Duration(milliseconds: 150), () {
      setState(() => hero = id);
    });
    WidgetsBinding.instance.addPostFrameCallback((_) {
      print('LAB $id');
    });
    return KeyEventResult.handled;
  }

  Widget label(String s, double size) => Text(
    s,
    style: TextStyle(
      fontSize: size,
      color: const Color(0xfff5f7ff),
      fontWeight: FontWeight.w600,
    ),
  );
  Widget art(int id, {bool large = false}) => Image.asset(
    'fixtures/${id % 96}.jpg',
    cacheWidth: large ? 640 : 320,
    fit: BoxFit.cover,
    gaplessPlayback: true,
  );
  @override
  Widget build(BuildContext context) => Focus(
    autofocus: true,
    onKeyEvent: move,
    child: ColoredBox(
      color: const Color(0xff09111e),
      child: FittedBox(
        fit: BoxFit.contain,
        child: SizedBox(
          width: 960,
          height: 540,
          child: Stack(
            children: [
              Positioned(
                right: 0,
                top: 0,
                width: 450,
                height: 180,
                child: art(hero, large: true),
              ),
              Positioned(
                left: 35,
                top: 34,
                child: label('NUVIO    /    DISCOVER', 15),
              ),
              Positioned(
                left: 35,
                top: 78,
                child: label('Horizon  ${hero + 1}', 36),
              ),
              for (int r = row; r < row + 3 && r < 24; r++) ...[
                Positioned(
                  left: 35,
                  top: 184.0 + 122 * (r - row),
                  child: label(
                    r == 0 ? 'Continue Watching' : 'Collection  $r',
                    14,
                  ),
                ),
                for (int j = 0; j < 6; j++) card(r, j),
              ],
            ],
          ),
        ),
      ),
    ),
  );
  Widget card(int r, int j) {
    final col = (cols[r] - 2).clamp(0, 34) + j;
    final id = r * 40 + col;
    final active = r == row && cols[r] == col;
    return Positioned(
      key: ValueKey(id),
      left: 35.0 + j * 150,
      top: 208.0 + 122 * (r - row),
      width: 140,
      height: 80,
      child: AnimatedScale(
        scale: active ? 1.06 : 1,
        duration: const Duration(milliseconds: 120),
        curve: Curves.linear,
        child: Container(
          foregroundDecoration: BoxDecoration(
            border: Border.all(
              width: 3,
              color: active ? const Color(0xff64ebd7) : const Color(0),
            ),
          ),
          child: Stack(
            fit: StackFit.expand,
            children: [
              art(id),
              Positioned(left: 9, bottom: 6, child: label('${id + 1}', 13)),
            ],
          ),
        ),
      ),
    );
  }
}
