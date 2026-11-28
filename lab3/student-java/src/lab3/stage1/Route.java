package lab3.stage1;

import java.util.List;

/**
 * Весь маршрут:
 *
 * @param flightIds - список перелетов
 * @param price     - общая цена
 * @param duration  - место прибытмя
 */
public record Route(List<Integer> flightIds, int price, int duration) {
}