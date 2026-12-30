#!/usr/bin/env python3
"""Writes core/src/main/resources/local_menus.tsv: menus of places that publish no nutrition and whose websites refuse servers.

Each dish is what the menu says is on the plate, in usual restaurant portions (cooked grams), added up from foods.tsv. To correct a dish, change its line and
run this again. Columns: place, dish, kcal, carbs, fat, protein, E for estimated, what's on the plate.
"""
import pathlib, re
RES = pathlib.Path(__file__).resolve().parent.parent / "core/src/main/resources"
FOODS = {}
for line in open(RES / "foods.tsv", encoding="utf-8"):
    c = line.split("\t"); FOODS.setdefault(c[1], [float(x) for x in c[2:6]])

# short name: (food in foods.tsv, how it's shown)
PARTS = {
    "chk": ("Chicken breast, grilled without sauce, skin not eaten", "grilled chicken"), "shc": ("Chicken breast, baked, broiled, or roasted, skin not eaten, from raw", "shredded chicken"),
    "stk": ("Beef, steak, NFS", "steak"), "rib": ("Beef, steak, ribeye, NS as to fat eaten", "ribeye steak"), "gb": ("Stewed seasoned ground beef, Mexican style", "seasoned ground beef"),
    "shb": ("Beef, steak, chuck", "shredded beef"), "prk": ("Barbecue pork, no sauce", "roast pork"), "cho": ("Chorizo", "chorizo"), "bac": ("Bacon, NS as to type of meat, cooked", "bacon"),
    "shr": ("Shrimp, steamed or boiled", "grilled shrimp"), "fsh": ("Shrimp, fried", "fried shrimp"), "til": ("Fish, tilapia, NFS", "tilapia"), "scl": ("Scallops, grilled", "scallops"), "crb": ("Imitation crab meat", "imitation crab"),
    "egg": ("Egg omelet or scrambled egg, NS as to fat", "eggs"), "hot": ("Hot dog, NFS", "hot dog"), "pat": ("Beef, ground, patty", "burger patty"), "ten": ("Restaurant, family style, chicken tenders", "chicken strips"),
    "rice": ("Restaurant, Mexican, spanish rice", "rice"), "bean": ("Restaurant, Mexican, refried beans", "refried beans"), "blk": ("Black beans, NFS", "black beans"), "fry": ("Restaurant, family style, french fries", "french fries"),
    "que": ("Cheese sauce", "cheese sauce"), "chs": ("Cheese, Mexican blend", "cheese"), "ame": ("Cheese, American", "american cheese"), "sc": ("Sour cream, regular", "sour cream"), "gua": ("Guacamole, NFS", "guacamole"), "avo": ("Avocado, raw", "avocado"),
    "let": ("Lettuce, raw", "lettuce"), "pic": ("Salsa, pico de gallo", "pico de gallo"), "sal": ("Salsa, red", "salsa"), "red": ("Enchilada sauce, red", "red sauce"), "grn": ("Enchilada sauce, green", "green sauce"),
    "veg": ("Peppers and onions, cooked, fat added", "peppers and onions"), "mix": ("Classic mixed vegetables, cooked, from restaurant", "vegetables"), "mus": ("Mushrooms, fresh, cooked with oil", "mushrooms"), "spi": ("Spinach, fresh, cooked with oil", "spinach"),
    "pin": ("Pineapple, raw", "pineapple"), "crn": ("Corn, raw", "corn"), "cab": ("Cabbage, green, raw", "cabbage"), "pot": ("Potato, baked, NFS", "potato"), "oil": ("Vegetable oil, NFS", "cooking oil"),
    "tf": ("Tortilla, flour", "flour tortilla"), "tc": ("Tortilla, corn", "corn tortilla"), "chip": ("Tortilla chips, plain", "tortilla chips"), "brd": ("Bread, French or Vienna", "french bread"), "bun": ("Roll, white, soft", "bun"),
    "tam": ("Tamale, NFS", "tamale"), "rel": ("Chiles rellenos, cheese-filled", "stuffed pepper"), "taq": ("Taquito, chicken", "taquito"), "tqb": ("Taquito, beef or pork", "taquito"), "moz": ("Mozzarella sticks, breaded, baked, or fried", "mozzarella sticks"),
    "win": ('Chicken "wings", plain, from fast food / restaurant', "chicken wings"), "bwi": ('Chicken "wings", boneless, with hot sauce, from other sources', "boneless wings"), "oni": ("Restaurant, family style, onion rings", "onion rings"),
    "bbq": ("Barbecue sauce", "barbecue sauce"), "coc": ("Cocktail sauce", "cocktail sauce"), "cae": ("Caesar dressing", "caesar dressing"), "ice": ("Ice cream, NFS", "ice cream"), "fic": ("Ice cream, fried", "fried ice cream"),
    "cor": ("Corn dog", "corn dog"), "grc": ("Grilled cheese sandwich, NFS", "grilled cheese"), "syr": ("Chocolate syrup", "chocolate syrup"), "ban": ("Banana, raw", "banana"),
    # Not in foods.tsv: usual recipes, per 100 g.
    "mol": ((165, 17, 9.5, 4.2), "mole sauce"), "brt": ((8, .5, .2, 1), "broth"), "pas": ((410, 47, 23, 5), "fried pastry"), "fla": ((145, 23, 4, 4.5), "flan"), "ckc": ((321, 25.5, 22.5, 5.5), "cheesecake"),
    # Italian. Steaks are weighed cooked, about three quarters of the size on the menu.
    "fil": ("Beef, steak, tenderloin", "cooked filet"), "nys": ("Beef, steak, strip, NS as to fat eaten", "cooked strip steak"), "del": ("Beef, steak, ribeye, NS as to fat eaten", "cooked ribeye"), "wag": ((330, 0, 26, 24), "cooked wagyu"),
    "srb": ((375, 0, 30, 26), "short rib"), "pst": ("Pasta, cooked", "pasta"), "gno": ("Gnocchi, potato", "gnocchi"), "ris": ((156, 20, 6.5, 4.5), "risotto"), "pol": ("Cornmeal mush, fat added", "polenta"),
    "ckp": ("Restaurant, Italian, chicken parmesan without pasta", "breaded chicken with sauce and cheese"), "sau": ("Spaghetti sauce", "red sauce"), "vsc": ((150, 7, 12.5, 2.5), "vodka sauce"), "bol": ((132, 6, 8.5, 8), "bolognese"),
    "bec": ("White sauce or gravy", "bechamel"), "mar": ((90, 8, 5, 1.5), "marsala sauce"), "dem": ("Gravy, beef", "demi-glace"), "pep": ((190, 5, 18, 2), "cream sauce"), "chm": ((358, 3, 38, 1), "chimichurri"), "pes": ("Pesto sauce", "pesto"),
    "ali": ("Mayonnaise, regular", "aioli"), "blu": ("Blue or roquefort cheese dressing", "gorgonzola dressing"), "evo": ("Olive oil", "olive oil"), "btr": ("Butter, stick", "butter"), "bal": ((262, 65, 0, .5), "balsamic reduction"), "hon": ("Honey", "honey"), "jam": ("Jam", "fig"),
    "par": ("Cheese, Parmesan, hard", "parmesan"), "fmz": ("Cheese, Mozzarella, NFS", "mozzarella"), "ric": ("Cheese, Ricotta", "ricotta"), "msc": ((434, 4.5, 44, 5), "mascarpone"), "bur": ((292, 2, 24, 17), "burrata"), "gor": ("Cheese, Blue or Roquefort", "gorgonzola"),
    "smn": ("Fish, salmon, grilled", "salmon"), "cal": ("Calamari, cooked", "calamari"), "fca": ("Calamari, fried", "fried calamari"), "fve": ((200, 20, 12, 3), "fried vegetables"), "cla": ("Clams, steamed or boiled", "clams"), "msl": ("Mussels", "mussels"), "lob": ("Lobster", "lobster"),
    "pro": ("Ham, prosciutto", "prosciutto"), "tom": ("Tomatoes, raw", "tomatoes"), "aru": ("Lettuce, arugula, raw", "arugula"), "cro": ("Croutons", "croutons"), "brs": ("Bread, sour dough, toasted", "grilled bread"), "bro": ("Broccoli, cooked, from restaurant", "broccolini"),
    "bru": ("Brussels sprouts, fresh, cooked, fat added", "brussels sprouts"), "car": ("Carrots, cooked, from restaurant", "carrots"), "msh": ("Potato, mashed, from restaurant", "whipped potatoes"), "rpo": ("Potato, roasted, from fresh, peel eaten, made with oil", "roasted potatoes"),
    "shm": ("Mushrooms, fresh, cooked with oil", "mushrooms"), "pnt": ("Pine nuts", "pine nuts"), "alm": ("Almonds, NFS", "almonds"),
    # Drinks
    "wre": ("Wine, red", "red wine"), "wwh": ("Wine, white", "white wine"), "wro": ("Wine, rose", "rosé"), "spk": ("Wine, white", "prosecco"), "mos": ((88, 12, 0, .1), "moscato"), "gin": ("Gin", "gin"), "vka": ("Vodka", "vodka"), "rum": ("Rum", "rum"), "teq": ("Tequila", "tequila"), "whi": ("Whiskey", "bourbon"),
    "liq": ("Liqueur", "liqueur"), "ape": ((140, 20, 0, 0), "aperitivo"), "cam": ((245, 24, 0, 0), "campari"), "ver": ((150, 14, 0, 0), "vermouth"), "crl": ((327, 25, 13, 3), "cream liqueur"), "sug": ((260, 65, 0, 0), "syrup"), "lem": ("Lemon juice, 100%, freshly squeezed", "lemon juice"),
    "orj": ("Orange juice, 100%, NFS", "blood orange juice"), "esp": ("Coffee, espresso", "espresso"), "sod": ((0, 0, 0, 0), "soda water"),
    "ber": ("Blackberries, raw", "berries"), "bee": ("Beer", "lager"), "lit": ((27, .9, 0, .3), "light beer"), "ult": ((26.8, .73, 0, .17), "light beer"), "ipa": ((59, 5, 0, .5), "ipa"), "ale": ((51, 4.5, 0, .5), "red ale"),
}
RB = "rice120 bean120 "; SIDE = "let40 gua45 pic30 "; TORT = "tc78 "; DINNER = RB + SIDE + TORT
CHIMI = "tf110 oil22 que75 bean120 rice120 let30 gua45 sc30 pic30"; JUMBO = "tf115 oil8 chs70 let30 gua45 sc30 pic30"; LQ = "tf70 oil5 chs50 let25 gua30 sc25 pic25"
SHELL = "tf90 oil22 let100 "; NACHO = "chip115 "; TOP = "let30 gua45 sc30 "
CS = "let120 cae45 par15 cro20"; WP = "msh200 msc25 btr10"; RP = "rpo200 par10"
MENUS = {"Valle Escondido": f"""
# Appetizers
Poblano Dip: que170 rel40
Valle Appetizer: rel90 win100 moz85 taq50 tf35 chs30
Shrimp & Bacon: fsh150 bac50 bbq40
Cheese Dip with Pico de Gallo: que170 pic50
Onion Rings: oni170
Boneless Chicken Wings (8): bwi230
Chicken Wings (8): win260
Cheese Sticks: moz170
Ground Beef with Cheese Dip: que170 gb85
Papas Locas: fry220 cho60 que80 chs30
Spinach Dip: que150 spi60
Guacamole Dip: gua115
Rancho Dip: bean90 que85
Cheese Dip: que170
Choriqueso: que150 cho85 pic40 tf90
Chips: chip85
# Lunch quesadillas
Lunch Quesadilla de Espinacas: chk85 spi40 {LQ}
Lunch Valle Quesadilla (ground beef): gb85 tf70 oil5 chs50 {RB}
Lunch Valle Quesadilla (shredded chicken): shc85 tf70 oil5 chs50 {RB}
Lunch Fish Quesadilla: til100 spi40 {LQ}
Lunch Quesadilla con Chorizo: chk70 cho40 pin40 {LQ}
Lunch Fajita Quesadilla (chicken): chk85 veg60 {LQ}
Lunch Fajita Quesadilla (steak): stk85 veg60 {LQ}
Lunch Shrimp Fajita Quesadilla: shr85 veg60 {LQ}
# Salads
Grilled Chicken Salad: {SHELL}chk150 veg40 pic40 chs40
Grilled Steak Salad: {SHELL}stk150 veg40 pic40 chs40
Taco Salad (chicken): {SHELL}shc115 bean100 chs40 pic40 sc40 gua45
Taco Salad (ground beef): {SHELL}gb115 bean100 chs40 pic40 sc40 gua45
El Valle Taco Salad: {SHELL}shr100 chk100 veg60 sc40 que75
Super Taco Salad: {SHELL}stk75 chk75 shr75 veg90 chs35 sc40 gua45
Shrimp Salad: {SHELL}shr170 veg90 chs40
House Salad: let120 pic50 chs25
Guacamole Salad: let70 gua60 pic30
Warm Cancun Salad: let150 shr100 crb75 mus50 spi50 crn40 pic40 avo50 chs35 chip25
Fajita Taco Salad: {SHELL}stk75 chk75 veg90 blk90 pic40 chs35
Warm Chicken Fajita Salad: let150 chk115 veg110 cae45 chs35 avo50 pic40 chip25
Warm Steak Fajita Salad: let150 stk115 veg110 cae45 chs35 avo50 pic40 chip25
Warm Shrimp Fajita Salad: let150 shr115 veg110 cae45 chs35 avo50 pic40 chip25
Warm Fish Fajita Salad: let150 til115 veg110 cae45 chs35 avo50 pic40 chip25
# Lunch
Lunch Taco Salad (chicken): {SHELL}shc85 bean80 chs30 pic30 sc30 gua35
Lunch Taco Salad (ground beef): {SHELL}gb85 bean80 chs30 pic30 sc30 gua35
Lunch Burrito Mojado: tf90 stk100 veg40 blk70 rice80 red90 pic30
Lunch Carnitas El Valle: prk130 veg40 {DINNER}
Valle Special (chicken): tf70 chk115 veg30 chs35 let30 pic30 sc30 rice120
Valle Special (steak): tf70 stk115 veg30 chs35 let30 pic30 sc30 rice120
Lunch Chimichanga (beef): tf70 oil14 shb85 que60 let40 gua45 sc30 bean120
Lunch Chimichanga (chicken): tf70 oil14 shc85 que60 let40 gua45 sc30 bean120
Lunch Texas Fajitas: stk55 chk55 shr55 veg150 oil8 {DINNER}
Lunch Fajitas (chicken): chk130 veg130 oil8 sc30 {DINNER}
Lunch Fajitas (steak): stk130 veg130 oil8 sc30 {DINNER}
Lunch Shrimp Fajitas: shr130 veg130 oil10 {DINNER}
Lunch Pork Burrito: tf80 prk115 que60 grn50 pic30 rice120
Lunch Clint's Burrito: tf110 bean80 stk70 chk70 veg30 let20 sc30 gua40 pic30 grn50 que60
Lunch Warm Fajita Salad: let120 chk85 veg90 cae35 chs25 avo40 pic30 chip20
Lunch Enchiladas Rancheras: tc52 gb55 shc55 chs25 red60 let30 sc30 gua35 pic30 rice120
Lunch Burrito Picoso: tf90 shc55 gb55 bean60 rice60 red60 que30 sc30
Lunch Arroz con Pollo: chk130 mus50 que75 oil5 {DINNER}
Lunch Burrito Verde: tf90 chk100 rice70 blk60 chs30 grn60 pic30 sc30
Lunch Mexican Stew: stk120 veg90 oil5 {RB}{TORT}
Lunch Burrito Ranchero: tf90 stk60 chk60 bean70 cho30 pin25 crn25 shr40 que75
Lunch Pollo Parrilla: rice180 chk110 shr60 que75
Lunch Pollo Norteno: chk130 mus40 pin40 mix60 rice150 que75 let40 gua45 tc78
Lunch Burrito Supreme (beef): tf70 gb100 red40 chs25 let30 pic30 sc30 rice120
Lunch Burrito Supreme (chicken): tf70 shc100 red40 chs25 let30 pic30 sc30 rice120
# Soups
Veggie Soup: brt300 rice60 pot70 cab50 pic60 taq90 sc30 chs20
Chicken & Rice Soup: brt350 shc115 rice100 pic40 avo50
# Quesadillas
Quesadilla Hawaiian: chk130 bac20 mus40 pin40 {JUMBO}
Shrimp Quesadilla: shr150 veg80 {JUMBO}
Quesadilla de Fajita (chicken): chk140 veg80 {JUMBO}
Quesadilla de Fajita (steak): stk140 veg80 {JUMBO}
Super Quesadilla: stk65 chk65 cho40 veg60 {JUMBO}
Fish Quesadilla: til150 spi50 {JUMBO}
Quesadilla con Chorizo: chk110 cho50 pin40 {JUMBO}
Cancun Quesadilla: shr85 crb70 mus40 crn30 spi30 que45 {JUMBO}
Quesadilla de Espinacas: chk140 spi60 {JUMBO}
# Specialties
Taquitos Mexicanos (chicken): taq200 let40 gua45 sc30 {RB}
Taquitos Mexicanos (beef): tqb200 let40 gua45 sc30 {RB}
Special Dinner: tc90 bean60 gb110 chs50 oil10 rel150 red60 tam120 {RB}
Paella Mexicana: chk75 stk75 shr75 veg100 oil8 rice200 que85 tf60
Dos Amigos: tf140 gb100 shc85 oil14 que75 red40 let30 pic30 sc30 {RB}
Molcajete: prk90 chk90 stk90 cho60 veg90 chs50 red80 oil8 {DINNER}
El Compadre (chicken): chk170 mus40 mix60 pin40 oil8 chs50 rice180
El Compadre (steak): stk170 mus40 mix60 pin40 oil8 chs50 rice180
Alambre Mexicano: cho70 bac25 hot60 pin50 crn40 veg90 rice180 chs45
Mexican Stew: stk170 veg120 oil8 {RB}{TORT}
La Peluza (chicken): chk170 rice250 que110
La Peluza (steak): stk170 rice250 que110
# Chicken
Pollo Asado: chk200 veg40 oil6 {DINNER}
Pollo a la Diabla: chk200 red90 oil6 {DINNER}
Pollo Norteno: chk200 mus50 pin40 mix60 que85 oil6 {DINNER}
Pollo con Mole: chk200 mol110 {DINNER}
Pollo el Ranchero: chk170 shr85 mus50 que85 oil6 {DINNER}
Pollo el Valle: chk170 cho50 pin40 que85 oil6 {DINNER}
Pollo Parrilla: chk170 shr75 que85 rice60 oil6 {DINNER}
Arroz con Pollo: chk180 mus50 que85 rice60 oil6 {DINNER}
Pollo Poblano: chk200 rel60 chs40 oil6 {DINNER}
Pollo con Espinacas: chk200 spi70 que85 {DINNER}
Pollo con Chorizo: chk190 cho60 que85 mus40 {DINNER}
Pollo Tequilas: chk200 mus50 veg30 que85 {DINNER}
Pollo Cancun: chk150 crb60 shr60 que85 mix70 {DINNER}
# Pork
Carnitas en Salsa Verde: prk180 grn110 {DINNER}
Carnitas el Valle: prk180 veg50 que85 {DINNER}
Carnitas: prk190 veg40 oil10 {DINNER}
# Steak
Bistec a la Mexicana: rib200 veg60 pic60 oil6 {DINNER}
Steak el Valle: rib200 shr75 mus40 veg30 chs45 oil6 {DINNER}
Carne Asada: rib190 veg60 oil6 {DINNER}
Steak Chipotle: rib200 shr75 mus40 que85 {DINNER}
Three Amigos: rib180 chk130 shr90 veg100 oil10 {DINNER}
Steak Ranchero: rib200 red100 {DINNER}
Chile Colorado: stk180 red120 oil6 {DINNER}
Steak Picadillo: rib180 veg60 mus40 pic50 oil6 {DINNER}
Steak Tampiqueno (with rice): rib200 egg110 bac25 {DINNER}
# Vegetarian
Vegetarian Nachos: {NACHO}que110 mus40 veg80 mix60 {TOP}
Black Beans & Spinach Burrito: tf100 spi50 mus40 veg50 mix50 blk90 que75 red50 rice120 let50
Veggie Fajitas: mus80 mix120 veg150 pin40 oil10 {DINNER}
Two Bean Burritos with Cheese Sauce: tf140 bean180 que80
Two Spinach & Cheese Enchiladas: tc52 spi60 chs55 red70 veg30 {RB}
Bean Burrito, Cheese Enchilada & Cheese Quesadilla: tf105 tc26 bean90 chs75 red40
Two Cheese-Stuffed Poblanos: rel280 que60 {RB}{TORT}
# Eggs
Huevos con Chorizo: egg110 cho60 {RB}{TORT}
Huevos Mexicanos: egg120 veg50 pic40 {RB}{TORT}
Huevos Rancheros: egg110 red80 {RB}{TORT}
# American, with french fries and a side salad
Philly Chicken with French Fries: bun70 chk130 veg60 chs35 oil6 fry150 let80
Philly Steak with French Fries: bun70 stk130 veg60 chs35 oil6 fry150 let80
Grilled Marinated Chicken Breast with French Fries: chk200 oil6 fry150 let80
Ribeye Steak with French Fries: rib230 oil6 fry150 let80
Cheeseburger with French Fries: bun60 pat130 ame25 fry150 let80
Grilled Chicken Breast Sandwich with French Fries: bun60 chk150 let20 pic20 fry150 let60
Chicken Strips with French Fries: ten200 fry150 let80
# Chimichangas
Chimichanga Vegetariana: mix120 mus40 veg80 {CHIMI}
Chimichanga Cancun: shr85 crb75 mus40 crn30 spi30 {CHIMI}
Shrimp Chimichanga: shr150 veg80 {CHIMI}
Classic Chimichanga (beef): shb130 tf110 oil22 que75 bean120 let30 pic30 sc30 gua45
Classic Chimichanga (chicken): shc130 tf110 oil22 que75 bean120 let30 pic30 sc30 gua45
Fajita Chimichanga (chicken): chk150 veg80 {CHIMI}
Fajita Chimichanga (steak): stk150 veg80 {CHIMI}
# Seafood
Tilapia a la Diabla: til200 red90 mus40 veg30 oil6 {DINNER}
Coctel de Camaron: shr250 coc300 avo60 pic80
Mar y Tierra: chk75 stk75 shr75 cho40 veg110 oil8 rice180 let40 gua45
Camarones BBQ: shr170 bac40 bbq70 rice120 blk120 let40 gua45
Camarones del Mar: scl85 shr100 veg40 spi50 que85 tf60 {RB}{SIDE}
Camarones a la Diabla: shr200 red110 veg50 oil10 {RB}let60
Filete Special: til140 scl60 shr75 veg60 mus40 mix60 oil14 rice150 brd60
Cancun Special: til170 fsh80 oil14 cae20 {RB}
Shrimp Deluxe: rice220 fsh170 let50 pic50
Camarones Veracruz: shr200 mus50 pic60 crn50 oil12 {RB}let50 brd60
Camarones al Mojo de Ajo: shr200 veg40 mus40 oil16 {DINNER}
Paella Cancun: til85 crb60 scl60 shr75 veg40 mus40 spi30 crn30 que85 let40 gua45 pic30 rice150 tf60
Shrimp & Rice: shr200 veg60 mus40 mix80 oil12 rice180 brd60
# Fajitas, for one
Steak Fajitas: stk200 veg200 oil12 {DINNER}
Chicken Fajitas: chk200 veg200 oil12 {DINNER}
Shrimp Fajitas: shr200 veg200 oil14 {DINNER}
Fajitas del Valle: stk50 chk50 shr50 prk50 cho40 veg200 oil10 {DINNER}
Chipotle & Pineapple Fajitas: chk200 veg150 mix60 pin50 que85 oil10 {DINNER}
Fajitas Picosas: stk70 chk70 shr70 veg200 red70 oil12 {DINNER}
Jose Cuervo Fajitas: stk55 chk55 shr55 til70 veg150 mix70 oil12 {DINNER}
Texas Fajitas: stk70 chk70 shr70 veg200 oil12 {DINNER}
Fajitas del Mar: scl85 shr100 crb60 veg150 mus50 oil14 {DINNER}
Hawaiian Fajitas: stk70 chk70 shr70 veg130 mus50 pin60 chs45 oil10 {DINNER}
# Nachos
Nachos Supreme: {NACHO}gb60 shc60 bean80 que110 {TOP}pic30
Steak Nachos: {NACHO}stk150 que130
Fajita Nachos (chicken): {NACHO}chk150 veg100 que130
Fajita Nachos (steak): {NACHO}stk150 veg100 que130
Grilled Chicken Nachos: {NACHO}chk150 que130
Nachos Tequilas: {NACHO}stk50 chk50 shr50 cho40 bean80 que110 mus40 veg40 pic30 {TOP}
Nachos Texanos: {NACHO}stk60 chk60 shr60 que110 pic30 {TOP}
Nachos Valle: {NACHO}blk90 chk110 cho40 crn40 pic40 que110
Nachos Mexicanos: {NACHO}chk110 cho50 pin40 pic40 que110
Cheese Nachos: {NACHO}que130
# Burritos
Burrito Mexicano (chicken): tf115 chk150 veg40 let20 avo50 pic30 grn50 que50 red50 rice120
Burrito Mexicano (steak): tf115 stk150 veg40 let20 avo50 pic30 grn50 que50 red50 rice120
Burrito Supreme Dinner (2): tf140 gb85 shc85 bean120 red60 chs40 let40 pic40 sc45
Clint's Burrito: tf115 bean100 stk85 chk85 veg40 let20 sc40 gua45 pic30 grn60 que85
Burrito Picoso: tf115 shc75 gb75 bean80 rice80 red70 que40 sc40
Burrito con Camarones: tf90 shr150 veg50 que85 oil6 rice120
Burrito Verde: tf115 chk150 veg40 rice100 blk90 chs45 grn80 pic30 sc40
Burrito Mojado: tf115 stk150 veg50 blk90 rice100 red120 pic30
Cheesesteak Burrito (chicken): tf100 chk150 veg50 que85 rice120
Cheesesteak Burrito (steak): tf100 stk150 veg50 que85 rice120
Burrito Ranchero: tf115 stk80 chk80 bean90 cho40 crn30 pin30 shr50 que85
Burrito Tequilas: tf100 chk150 red60 que60 sc30 let30 gua45 rice120
Burrito Regio (chicken): tf100 chk140 que70 cho40 rice120
Burrito Regio (pork): tf100 prk140 que70 cho40 rice120
Burrito Regio (steak): tf100 stk140 que70 cho40 rice120
Burrito Cancun: tf115 shr90 crb80 mus40 crn40 blk80 pic30 sc40 let20 spi40 que85
# Tacos
Tacos de Camaron (3): tc78 shr130 avo50 chs35 pic40 oil6
Veggie Tacos (2): let60 mix120 veg60 mus40 crn30 avo50 chs30 blk120
Tacos de Carne Asada (3): tc78 stk130 pic45 grn45 oil6
Tacos de Carnitas (3): tc78 prk130 pic45 grn45
Tacos al Pastor (3): tc78 stk130 red40 pic45 grn45 oil6
Tacos Campechanos (3): tc78 stk85 cho45 pin40 chs35 pic45 grn45
Tacos el Valle (2, chicken): tf70 chk110 let30 pic40 sc40 grn45
Tacos el Valle (2, steak): tf70 stk110 let30 pic40 sc40 grn45
Fish Tacos (3): tc78 til140 cab50 cae30 blk120 oil6
# Enchiladas
Enchiladas Cancun (3): tc78 shr90 crb75 mus40 crn40 spi40 que85 {RB}
Enchiladas Verdes (3): tc78 shc130 chs30 grn110 sc40 veg20 {RB}
Shrimp Enchiladas (3): tc78 shr140 veg40 que85 oil6 {RB}
Enchiladas de Mole (3): tc78 shc130 chs35 mol120 {RB}
Enchiladas Mexicanas (2): tc52 chs55 prk85 veg50 que60 red50 rice120 let30 pic30 gua45 sc30
Enchiladas Banderas (3): tc78 chs90 red50 que45 grn50 {RB}
Enchiladas Rancheras (3): tc78 gb45 shc45 chs60 red90 let30 pic30 sc40 gua45 rice120
Golden Enchiladas (3, beef): tc78 oil18 shb130 que75 red60 sc40 let30 pic30 avo40
Golden Enchiladas (3, chicken): tc78 oil18 shc130 que75 red60 sc40 let30 pic30 avo40
Enchiladas Super Rancheras (5): tc130 gb45 shc45 shb45 bean50 chs75 red130 let40 pic40 sc45
Enchiladas Taxquenas (3): tc78 chk120 que75 cho40 pin40 crn40 {RB}
# A la carte
Chalupa: tc30 oil6 bean70 let25 chs20 gua30 pic20
Tostada: tc30 oil6 gb60 let25 pic20 sc20 chs20
Chile Poblano (cheese): rel170 red40
Tamale: tam130 red30
Cheese Enchilada: tc26 chs30 red35 oil3
Ground Beef Enchilada: tc26 gb45 chs12 red35 oil3
Chicken Enchilada: tc26 shc45 chs12 red35 oil3
Shredded Beef Enchilada: tc26 shb45 chs12 red35 oil3
Beef Burrito: tf70 gb100 red40 chs15
Chicken Burrito: tf70 shc100 red40 chs15
Bean Burrito: tf70 bean120 red40 chs15
Shrimp Burrito: tf70 shr100 veg20 que40 oil4
Grilled Chicken Burrito: tf70 chk100 veg20 que40 oil4
Grilled Steak Burrito: tf70 stk100 veg20 que40 oil4
Beef & Bean Burrito: tf70 gb60 bean60 red40 chs15
Beef & Nacho Cheese Burrito: tf70 gb100 que60
Burrito Supreme: tf70 gb100 red40 chs20 let25 pic25 sc30
Cheese Quesadilla: tf45 chs45 oil3
Beef Quesadilla: tf45 chs40 gb50 oil3
Shredded Chicken Quesadilla: tf45 chs40 shc50 oil3
Grilled Chicken Quesadilla: tf45 chs40 chk60 oil3
Grilled Steak Quesadilla: tf45 chs40 stk60 oil3
Veggie Quesadilla: tf45 chs40 veg40 mus20 oil3
Beef Taco: tc26 oil4 gb50 let12 chs10
Chicken Taco: tc26 oil4 shc50 let12 chs10
# Extras
Mexican Rice: rice120
Refried Beans: bean120
Extra Grilled Chicken: chk115
Extra Grilled Steak: stk115
Extra Grilled Shrimp: shr100 oil4
Shredded Cheese: chs30
Sour Cream: sc45
Pico de Gallo: pic60
Extra Salsa: sal100
# Kids
Kid's Mini Nachos: chip45 gb45 que60
Kid's Cheese Quesadilla: tf45 chs40 oil3 rice80 bean80
Kid's Taco: tc26 oil4 gb50 let12 chs10 rice80 bean80
Kid's Burrito: tf50 gb70 red30 chs12 rice80 bean80
Kid's Chicken Tenders with French Fries: ten90 fry85
Kid's Breaded Shrimp with French Fries: fsh85 fry85
Kid's Cheeseburger with French Fries: bun45 pat75 ame20 fry85
Kid's Enchilada: tc26 gb45 chs12 red35 rice80 bean80
Kid's Hot Dog with French Fries: hot50 bun40 fry85
Kid's Corn Dog with French Fries: cor80 fry85
Kid's Grilled Cheese with French Fries: grc100 fry85
Kid's Grilled Chicken with French Fries: chk85 fry85
# Desserts
Fried Ice Cream: fic150 syr20
Sopapilla: pas85 syr15
Sopapilla with Ice Cream: pas85 syr15 ice90
Churros & Ice Cream: pas85 syr20 ice90
Flan: fla150
Banana Chimichanga: ban100 tf55 oil12 ice90 syr30
Cheesecake Chimichanga: ckc110 tf55 oil12 syr30
""", "Giulietta's": f"""
# Bread and antipasti
Bread Service, Classic: brd140 evo30 bal15
Whipped Ricotta: ric115 hon20 brs100 evo10
Beef Carpaccio: fil70 ali25 aru30 par15
Imported Burrata: bur115 pes35 tom80 bal15 evo10
Fritto Misto: fca130 fsh60 fve60 ali40
Lobster Arancini: ris170 brs25 oil15 lob50 msc25
# Salads
Caesar Salad: {CS}
Wedge alla Grigia: let180 blu60 bac25 tom40 bal10
# Pastas
Rigatoni alla Vodka: pst260 vsc170 par20
Rigatoni alla Vodka with Chicken: pst260 vsc170 par20 chk140
Rigatoni alla Vodka with Shrimp: pst260 vsc170 par20 shr110 evo5
Linguine al Limone: pst260 btr25 evo12 par20 ric40 cro15
Linguine al Limone with Chicken: pst260 btr25 evo12 par20 ric40 cro15 chk140
Linguine al Limone with Shrimp: pst260 btr25 evo17 par20 ric40 cro15 shr110
Lasagna Bolognese Rotolo: pst150 bol150 bec80 par15 fmz50
Frutti di Mare: pst240 cla40 msl50 shr70 cal60 sau110 evo25
Short Rib Tortelloni: pst170 srb90 ric50 par15 btr25
# Steaks
Filet Mignon (8 oz), steak only: fil170 btr5
Filet Mignon (8 oz) with Caesar and whipped potatoes: fil170 btr5 {CS} {WP}
Filet Mignon (8 oz) with Caesar and roasted potatoes: fil170 btr5 {CS} {RP}
NY Strip (14 oz), steak only: nys298 btr5
NY Strip (14 oz) with Caesar and whipped potatoes: nys298 btr5 {CS} {WP}
NY Strip (14 oz) with Caesar and roasted potatoes: nys298 btr5 {CS} {RP}
Delmonico Ribeye (16 oz), steak only: del340 btr5
Delmonico Ribeye (16 oz) with Caesar and whipped potatoes: del340 btr5 {CS} {WP}
Delmonico Ribeye (16 oz) with Caesar and roasted potatoes: del340 btr5 {CS} {RP}
Australian Wagyu NY Strip (12 oz), steak only: wag255 btr5
Australian Wagyu NY Strip (12 oz) with Caesar and whipped potatoes: wag255 btr5 {CS} {WP}
Australian Wagyu NY Strip (12 oz) with Caesar and roasted potatoes: wag255 btr5 {CS} {RP}
# Additions
Garlic Herb Butter: btr28
Truffle Butter: btr28
Italian Chimichurri: chm45
Green Peppercorn Sauce: pep60
Gorgonzola & Peppers: gor40 veg50
Scampi: shr85 btr20
# Mains
Chicken Parmigiana: ckp230 pst180 sau100 fmz40
Chicken Marsala: chk200 mar110 shm60 pro15 gno150 btr15 evo10
Faroe Island Salmon: smn170 ris180 gor25 bro85 pnt12 hon10
Amarone Braised Short Rib: srb180 pol200 msc20 car85 dem60
# Sides
Crispy Brussels Sprouts: bru170 jam20 alm15 bac20 evo10
Roasted Potatoes: {RP}
Charred Broccolini: bro150 cro10 par10
Balsamic Roasted Mushrooms: shm170 bal15 evo8
Mascarpone Whipped Potatoes: {WP}
# Drinks
Verona Spritz: ape65 orj30 spk90
La Scala Spritz: liq40 spk90 lem15
Juliet: gin45 liq20 ber25 lem25 sug15
La Dolce Mora: wre90 liq30 ber25 lem25 sug10
Amalfi: liq30 rum45 ver25 sod60
Rosso Veronese: teq50 orj30 lem25 ape20 sug15
Romeo's Negroni: gin30 cam30 ver30
Nocino Old Fashioned: whi60 liq15 sug10
Espresso Martini: vka45 esp30 crl30 sug5
Bacio Amaro (no alcohol): sug30 sod120
Phony Negroni (no alcohol): sug30 sod120
Spritz Botanico (no alcohol): sug20 sod150
Aperol Spritz-ish (no alcohol): sug30 sod150
Benton Lane Pinot Noir (6 oz glass): wre177
Nino Negri Quadrio Valtellina Superiore (6 oz glass): wre177
Vietti Tre Vigne Barbera d'Asti (6 oz glass): wre177
Cecchi Chianti Classico (6 oz glass): wre177
Pasqua Passimento Romeo & Juliet (6 oz glass): wre177
Querciabella Mongrana Super Tuscan (6 oz glass): wre177
Cusumano Nero d'Avola (6 oz glass): wre177
Justin Cabernet Sauvignon (6 oz glass): wre177
Terlato Pinot Grigio (6 oz glass): wwh177
Inama Soave Classico (6 oz glass): wwh177
Robert Mondavi Sauvignon Blanc (6 oz glass): wwh177
Villa Antinori Toscano Bianco (6 oz glass): wwh177
Daybreak White Blend (6 oz glass): wwh177
Cave de Lugny Charme Chardonnay (6 oz glass): wwh177
Freixenet Prosecco (6 oz glass): spk177
Saracco Moscato d'Asti (6 oz glass): mos177
Pasqua 11 Minutes Rosé (6 oz glass): wro177
Peroni: bee355
Miller Lite: lit355
Michelob Ultra: ult355
Stella Artois: bee355
Rhinegeist Truth: ipa355
Quaff On! Hoosier Red Ale: ale355
"""}

out = []
for place, dishes in MENUS.items():
    seen = set(); drinks = False
    for line in dishes.strip().splitlines():
        if line.startswith("#"): drinks = line == "# Drinks"; continue
        name, parts = line.rsplit(": ", 1)
        assert name.lower() not in seen, name
        seen.add(name.lower())
        total = [0.0] * 4; shown = {}; rich = {}
        for p in parts.split():
            key, grams = re.fullmatch(r"([a-z]+)([\d.]+)", p).groups(); food, label = PARTS[key]; grams = float(grams)
            for i, v in enumerate(FOODS[food] if isinstance(food, str) else food): total[i] += v * grams / 100
            shown[label] = shown.get(label, 0) + grams
            rich[label] = rich.get(label, 0) + (FOODS[food] if isinstance(food, str) else food)[0] * grams / 100
        # Whole ounces of what matters; a spoon of something is only worth listing when it's rich.
        big = [f"{max(1, round(g / (29.57 if drinks else 28.35)))} oz {l}" for l, g in shown.items() if g >= (25 if drinks else 40) or rich.get(l, 0) >= 100 or len(shown) == 1][:7]
        off = abs(4 * total[1] + 9 * total[2] + 4 * total[3] - total[0])
        # Alcohol has calories of its own.
        assert drinks or off <= max(40, total[0] * .12), (name, total)
        out.append("\t".join([place, name, str(int(round(total[0] / 5) * 5))] + [str(round(v)) for v in total[1:]] + ["E", ", ".join(big)]))
(RES / "local_menus.tsv").write_text("\n".join(out) + "\n", encoding="utf-8")
print(len(out), "dishes")
