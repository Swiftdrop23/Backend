-- Member 10: more towns, suburbs and common spellings for every zone (for example Koswaththa / Koswatta).
-- Only names that are not in any zone yet are added; existing zones and pricing are not changed.

UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Koswatta', 'Koswaththa', 'Thalawathugoda', 'Talawatugoda', 'Pelawatta', 'Pelawatte', 'Nawala', 'Narahenpita', 'Kirulapone', 'Wellawatte', 'Wellawatta', 'Bambalapitiya', 'Kollupitiya', 'Borella', 'Maradana', 'Dematagoda', 'Grandpass', 'Mattakkuliya', 'Modara', 'Kotahena', 'Pettah', 'Havelock Town', 'Thimbirigasyaya', 'Pamankada', 'Kalubowila', 'Kohuwala', 'Pepiliyana', 'Gangodawila', 'Delkanda', 'Wijerama', 'Pannipitiya', 'Mattegoda', 'Polgasowita', 'Meegoda', 'Godagama', 'Hokandara', 'Angoda', 'Mulleriyawa', 'Kotikawatta', 'Orugodawatta', 'Sedawatta', 'Thalangama', 'Embuldeniya', 'Attidiya', 'Bellanwila', 'Wattegedara', 'Kalalgoda', 'Hiripitiya', 'Kolamunna', 'Moratumulla', 'Rawathawatta', 'Katubedda', 'Lakshapathiya', 'Egoda Uyana', 'Soysapura', 'Angulana', 'Borupana', 'Dehiwala-Mount Lavinia', 'Seethawaka', 'Puwakpitiya', 'Kosgama']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Colombo');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Hendala', 'Welisara', 'Mabola', 'Peliyagoda', 'Dalugama', 'Yakkala', 'Imbulgoda', 'Weliweriya', 'Kirindiwela', 'Pugoda', 'Radawana', 'Kalagedihena', 'Udugampola', 'Kochchikade', 'Pamunugama', 'Uswetakeiyawa', 'Kapuwatta', 'Ekala', 'Thudella', 'Batuwatta', 'Heiyanthuduwa', 'Sapugaskanda', 'Makola', 'Attanagalla', 'Dompe', 'Malwana']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Gampaha');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Moragahahena', 'Millaniya', 'Dodangoda', 'Payagala', 'Maggona', 'Induruwa', 'Bulathsinhala', 'Palindanuwara', 'Baduraliya', 'Walallawita', 'Mathugama', 'Waskaduwa', 'Katukurunda', 'Nagoda', 'Bombuwala', 'Morontuduwa', 'Gonapola', 'Raigama', 'Kehelwatta']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Kalutara');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Ampitiya', 'Mahaiyawa', 'Gelioya', 'Hindagala', 'Kiribathkumbura', 'Menikhinna', 'Madawala', 'Galagedara', 'Hataraliyadda', 'Harispattuwa', 'Pujapitiya', 'Medadumbara', 'Panvila', 'Udunuwara', 'Yatinuwara', 'Doluwa', 'Pathadumbara', 'Thalathuoya', 'Hanguranketha', 'Rikillagaskada', 'Ulapane', 'Polgolla', 'Hasalaka', 'Werellagama']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Kandy');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Pallepola', 'Yatawatta', 'Laggala', 'Wilgamuwa', 'Ambanganga', 'Elkaduwa', 'Palapathwala', 'Kaikawala', 'Inamaluwa', 'Kandalama']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Matale');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Kotmale', 'Pundaluoya', 'Agarapathana', 'Lindula', 'Bogawantalawa', 'Norwood', 'Dickoya', 'Ginigathena', 'Hanguranketa', 'Mathurata', 'Watagoda', 'Kandapola']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Nuwara Eliya');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Rathgama', 'Dodanduwa', 'Akmeemana', 'Imaduwa', 'Koggala', 'Thalpe', 'Neluwa', 'Udugama', 'Yakkalamulla', 'Batapola', 'Kosgoda', 'Balapitiya', 'Ahungalla', 'Wanduramba', 'Poddala', 'Hapugala']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Galle');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Kotawila', 'Pamburana', 'Thihagoda', 'Devinuwara', 'Gandara', 'Kekanadura', 'Malimbada', 'Pitabeddara', 'Mulatiyana', 'Athuraliya', 'Welipitiya', 'Kotapola', 'Pasgoda', 'Morawaka', 'Kirinda Puhulwella', 'Dondra']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Matara');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Lunugamvehera', 'Angunakolapelessa', 'Walasmulla', 'Okewela', 'Katuwana', 'Middeniya', 'Ranna', 'Hungama', 'Kirinda', 'Bandagiriya']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Hambantota');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Chankanai', 'Chunnakam', 'Kopay', 'Tellippalai', 'Uduvil', 'Manipay', 'Karainagar', 'Velanai', 'Delft', 'Maruthankerny', 'Kodikamam', 'Nelliady', 'Karaveddy']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Jaffna');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Poonakary', 'Kandavalai', 'Akkarayankulam']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Kilinochchi');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Nanattan', 'Musali', 'Pesalai', 'Adampan']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Mannar');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Omanthai', 'Puliyankulam', 'Settikulam', 'Poovarasankulam']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Vavuniya');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Maritimepattu', 'Thunukkai', 'Manthai East', 'Mankulam', 'Mallavi']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Mullaitivu');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Chenkalady', 'Vakarai', 'Kokkadicholai', 'Vellaveli', 'Arayampathy', 'Oddamavadi', 'Kiran', 'Paddiruppu']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Batticaloa');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Uhana', 'Mahaoya', 'Padiyathalawa', 'Damana', 'Lahugala', 'Thirukkovil', 'Nintavur', 'Addalaichenai', 'Karaitivu', 'Irakkamam', 'Navithanveli']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Ampara');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Gomarankadawala', 'Morawewa', 'Seruwila', 'Thambalagamuwa', 'Kuchchaveli', 'Pulmoddai', 'Verugal', 'Kanniya', 'China Bay', 'Uppuveli']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Trincomalee');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Ibbagamuwa', 'Melsiripura', 'Ridigama', 'Bingiriya', 'Hettipola', 'Galgamuwa', 'Kobeigane', 'Rasnayakapura', 'Polpithigama', 'Ganewatta', 'Bamunakotuwa', 'Kotavehera', 'Udubaddawa', 'Dodangaslanda', 'Mallawapitiya', 'Katupotha', 'Weerambugedara', 'Pothuhera', 'Wellawa', 'Rideegama']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Kurunegala');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Madampe', 'Mahawewa', 'Arachchikattuwa', 'Karuwalagaswewa', 'Mundalama', 'Pallama', 'Nawagattegama', 'Mahakumbukkadawala', 'Vanathavilluwa', 'Norochcholai', 'Thoduwawa']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Puttalam');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Nochchiyagama', 'Rajanganaya', 'Talawa', 'Thirappane', 'Horowpothana', 'Kebithigollewa', 'Padaviya', 'Nachchaduwa', 'Ipalogama', 'Palagala', 'Nuwaragam Palatha', 'Rambewa', 'Kahatagasdigiliya', 'Maradankadawala', 'Galnewa']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Anuradhapura');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Dimbulagala', 'Lankapura', 'Elahera', 'Manampitiya', 'Giritale', 'Jayanthipura', 'Sevanapitiya', 'Pulasthigama', 'Akkara 45']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Polonnaruwa');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Lunugala', 'Soranathota', 'Meegahakivula', 'Kandaketiya', 'Rideemaliyadda', 'Uva Paranagama', 'Haldummulla', 'Ekiriyankumbura', 'Demodara', 'Kumbalwela']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Badulla');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Thanamalwila', 'Sevanagala', 'Medagama', 'Badalkumbura', 'Madulla', 'Kotiyagala', 'Okkampitiya', 'Inginiyagala']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Monaragala');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Godakawela', 'Kalawana', 'Nivithigala', 'Kolonna', 'Weligepola', 'Opanayake', 'Imbulpe', 'Ayagama', 'Elapatha', 'Kiriella', 'Kuruvita', 'Palmadulla']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Ratnapura');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Aranayake', 'Deraniyagala', 'Galigamuwa', 'Bulathkohupitiya', 'Hemmathagama', 'Dedigama', 'Pinnawala', 'Karawanella']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM delivery_zones o, unnest(o.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Kegalle');
