# Этап 0
./stress 10000 none v1:
1. stress V1, window=none: 10000 runs, 3718 overdrafts (37.18%)
2. stress V1, window=none: 10000 runs, 4186 overdrafts (41.86%)
3. stress V1, window=none: 10000 runs, 3153 overdrafts (31.53%)

./stress 10000 yield v1:
1. stress V1, window=yield: 10000 runs, 9447 overdrafts (94.47%)
2. stress V1, window=yield: 10000 runs, 9747 overdrafts (97.47%)
3. stress V1, window=yield: 10000 runs, 9632 overdrafts (96.32%)

./stress 1000 sleep v1 
1. stress V1, window=sleep: 1000 runs, 1000 overdrafts (100.00%)
2. stress V1, window=sleep: 1000 runs, 1000 overdrafts (100.00%)
3. stress V1, window=sleep: 1000 runs, 1000 overdrafts (100.00%)

Зависит от планировика ОС. + числа различаются из-за недетерминированного чередования потоков. В V1 проверка баланса и списание не составляют единую атомарную операцию, поэтому овердрафт возникает, когда оба потока успевают проверить баланс до первого списания

0 овердрафтов -- все равно лишь частный случай, корректности не доказывает

# Этап 1
